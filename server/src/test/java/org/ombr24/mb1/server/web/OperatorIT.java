package org.ombr24.mb1.server.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ombr24.mb1.server.importer.ExcelImportParser;
import org.ombr24.mb1.server.importer.ImportService;
import org.ombr24.mb1.server.importer.TestWorkbooks;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest(properties = "DB_PASSWORD=unused")
@AutoConfigureMockMvc
class OperatorIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

    @Autowired
    MockMvc mvc;
    @Autowired
    PeopleService people;
    @Autowired
    ImportService importService;
    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;
    @Autowired
    SheetService sheets;
    @Autowired
    org.ombr24.mb1.server.report.ReportService reports;

    @BeforeEach
    void freshData(@TempDir Path dir) throws Exception {
        jdbc.execute("TRUNCATE division, person, position, generated_report, audit_log RESTART IDENTITY CASCADE");
        TestWorkbooks.golden(dir);
        importService.save(new ExcelImportParser().parse(dir.resolve("1.xlsx"), dir.resolve("numbers.xlsx")),
                Set.of("БД"), Map.of(), Map.of());
    }

    @Test
    @WithMockUser(username = "operator", roles = "OPERATOR")
    void peopleAttachmentsNumbersAndReports() throws Exception {
        LocalDate day1 = TestWorkbooks.DAY1;
        long first = id("division", "name", "1 мр");
        long second = id("division", "name", "2 мр");

        people.add("operator", first, "  Новий   Назар ", "солдат");
        long person = id("person", "full_name", "Новий Назар");
        assertThatThrownBy(() -> people.add("operator", first, "Новий Назар", "солдат"))
                .hasMessageContaining("вже є");

        jdbc.update("INSERT INTO daily_assignment (person_id, day, position_code, rank_snapshot) "
                + "VALUES (?, ?, 'КП', 'солдат'), (?, ?, 'КП', 'солдат')", person, day1, person, day1.plusDays(1));
        people.edit("operator", person, "Новий Назар", "сержант", day1.plusDays(1));
        assertThat(jdbc.queryForList("SELECT rank_snapshot FROM daily_assignment WHERE person_id = ? ORDER BY day",
                String.class, person)).containsExactly("солдат", "сержант");

        people.attach("operator", person, second, day1, null);
        assertThatThrownBy(() -> people.attach("operator", person, second, day1.plusDays(5), null))
                .hasMessageContaining("вже придана");
        people.makeCommander("operator", first, person, day1, latest(first));

        people.depart("operator", person, day1.plusDays(1));
        assertThat(count("daily_assignment WHERE person_id = " + person)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT ends_on FROM attachment WHERE person_id = ?",
                LocalDate.class, person)).isEqualTo(day1);
        assertThat(commanderOn(first, day1)).isEqualTo(person);
        assertThat(commanderOn(first, day1.plusDays(1))).isNull();

        // сторінки відкриваються з даними
        mvc.perform(get("/people").param("division", String.valueOf(first))).andExpect(status().isOk());
        mvc.perform(post("/reports/numbers").with(csrf()).param("date", day1.toString())
                .param("number-" + first, "555")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/reports").param("date", day1.toString())).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("555")));

        byte[] zip = mvc.perform(post("/reports/generate").with(csrf())
                        .param("from", day1.toString()).param("to", day1.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        List<String> names = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                names.add(entry.getName());
            }
        }
        assertThat(names).contains("01.12.2026.txt", "01.12.2026_1 мр.json");

        long stored = jdbc.queryForObject("SELECT min(id) FROM generated_report", Long.class);
        mvc.perform(get("/reports/file/" + stored)).andExpect(status().isOk());
        mvc.perform(get("/reports").param("date", day1.toString())).andExpect(status().isOk());

        // бракує номерів: повертаємось на сторінку з поясненням
        mvc.perform(post("/reports/generate").with(csrf())
                        .param("from", "2027-01-01").param("to", "2027-01-01"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("error"));
    }

    @Test
    @WithMockUser(username = "operator", roles = "OPERATOR")
    void transferKeepsPastDaysInOldDivision() throws Exception {
        LocalDate day1 = TestWorkbooks.DAY1;
        LocalDate day2 = day1.plusDays(1);
        long first = id("division", "name", "1 мр");
        long second = id("division", "name", "2 мр");
        long person = id("person", "full_name", "Тестенко Тарас Тестович");
        String before = text(day1);

        people.transfer("operator", person, second, day2);

        assertThat(text(day1)).isEqualTo(before);
        String after = text(day2);
        assertThat(after.substring(after.indexOf("2 мр\r\n"))).contains("ТЕСТЕНКО");
        assertThat(after.substring(0, after.indexOf("2 мр\r\n"))).doesNotContain("ТЕСТЕНКО");
        assertThat(cell(first, person, day1)).isTrue();
        assertThat(cell(first, person, day2)).isFalse();
        assertThat(cell(second, person, day1)).isFalse();
        assertThat(cell(second, person, day2)).isTrue();
        assertThatThrownBy(() -> people.transfer("operator", person, first, day1))
                .hasMessageContaining("спершу скасуйте");
        assertThatThrownBy(() -> people.attach("operator", person, id("division", "name", "мп"), day1, null))
                .hasMessageContaining("перетинає переведення");
        mvc.perform(get("/people").param("division", String.valueOf(second))).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("1 мр → 2 мр")));
        mvc.perform(get("/sheet").param("division", String.valueOf(first)).param("month", "2026-12"))
                .andExpect(status().isOk());

        people.cancelTransfer("operator", jdbc.queryForObject("SELECT id FROM transfer", Long.class));
        assertThat(cell(first, person, day2)).isTrue();
    }

    @Test
    void transferredPersonIsNotShownInOtherDivisionsMonths() {
        LocalDate day1 = TestWorkbooks.DAY1;
        long first = id("division", "name", "1 мр");
        long second = id("division", "name", "2 мр");
        YearMonth november = YearMonth.of(2026, 11);
        YearMonth december = YearMonth.of(2026, 12);
        YearMonth january = YearMonth.of(2027, 1);
        long moved = newPerson(first, "Переведений Прохір");
        people.transfer("operator", moved, second, day1.plusDays(9));

        List<SheetService.Cell> old = row(first, moved, december).orElseThrow().cells();
        assertThat(old.get(8).active()).isTrue();
        assertThat(old.get(9).active()).isFalse();
        assertThat(old.get(9).note()).isEqualTo("у підрозділі 2 мр");
        List<SheetService.Cell> next = row(second, moved, december).orElseThrow().cells();
        assertThat(next.get(8).active()).isFalse();
        assertThat(next.get(9).active()).isTrue();
        assertThat(row(first, moved, january)).isEmpty();
        assertThat(row(second, moved, november)).isEmpty();
        assertThat(row(second, moved, january).orElseThrow().cells())
                .hasSize(31).allMatch(SheetService.Cell::active);

        // переведення з першого числа: у старому підрозділі січня вже немає
        long later = newPerson(first, "Пізніший Петро");
        people.transfer("operator", later, second, january.atDay(1));

        assertThat(row(first, later, january)).isEmpty();
        assertThat(row(first, later, december).orElseThrow().cells())
                .hasSize(31).allMatch(SheetService.Cell::active);
    }

    @Test
    @WithMockUser(username = "operator", roles = "OPERATOR")
    void commanderIsAppointedFromDate() throws Exception {
        LocalDate day1 = TestWorkbooks.DAY1;
        LocalDate day10 = day1.plusDays(9);
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long a = newPerson(first, "Перший Панас");
        long b = newPerson(first, "Другий Данило");

        people.makeCommander("operator", first, a, day1, 0);
        people.makeCommander("operator", first, b, day10, latest(first));

        assertThat(commanderOn(first, day10.minusDays(1))).isEqualTo(a);
        assertThat(commanderOn(first, day10)).isEqualTo(b);
        assertThat(people.commanders(first)).extracting(PeopleService.Commander::personId, PeopleService.Commander::last)
                .containsExactly(tuple(b, true), tuple(a, false));
        assertThat(jdbc.queryForList("SELECT user_login, person_id, day, old_value, new_value FROM audit_log "
                + "WHERE action = 'division.commander' ORDER BY id"))
                .extracting(r -> r.get("user_login"), r -> r.get("person_id"), r -> r.get("day").toString(),
                        r -> r.get("old_value"), r -> r.get("new_value"))
                .containsExactly(
                        tuple("operator", a, day1.toString(), "підрозділ " + first + ", командир немає",
                                "підрозділ " + first + ", командир " + a),
                        tuple("operator", b, day10.toString(), "підрозділ " + first + ", командир " + a,
                                "підрозділ " + first + ", командир " + b));

        // призначення з цієї або пізнішої дати вже є
        assertThatThrownBy(() -> people.makeCommander("operator", first, a, day10, latest(first)))
                .hasMessageContaining("з цієї або пізнішої дати");
        assertThatThrownBy(() -> people.makeCommander("operator", first, a, day10.minusDays(3), latest(first)))
                .hasMessageContaining("з цієї або пізнішої дати");
        assertThatThrownBy(() -> people.makeCommander("operator", first, b, day10.plusDays(2), latest(first)))
                .hasMessageContaining("вже командир на цю дату");

        // майбутнє призначення не забирає позначку в нинішнього командира
        LocalDate future = LocalDate.now().plusDays(10);
        mvc.perform(post("/people/commander").with(csrf()).param("division", String.valueOf(first))
                        .param("person", String.valueOf(a)).param("from", future.toString())
                        .param("expected", String.valueOf(latest(first))))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("message"));
        assertThat(commanderOn(first, future)).isEqualTo(a);
        assertThat(people.people(first)).filteredOn(PeopleService.Person::commander)
                .extracting(PeopleService.Person::id).containsExactly(b);
        mvc.perform(get("/people").param("division", String.valueOf(first))).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Другий Данило (командир)")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "name=\"expected\" value=\"" + latest(first) + "\"")));
    }

    @Test
    void commanderMustBelongToDivisionOnThatDate() {
        LocalDate day1 = TestWorkbooks.DAY1;
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long second = id("division", "name", "2 мр");
        long stranger = newPerson(second, "Чужий Чеслав");
        long attached = newPerson(second, "Приданий Пилип");
        people.attach("operator", attached, first, day1, null);
        long departed = newPerson(first, "Вибулий Василь");
        people.depart("operator", departed, day1.plusDays(3));

        assertThatThrownBy(() -> people.makeCommander("operator", first, stranger, day1, 0))
                .hasMessageContaining("в іншому підрозділі");
        assertThatThrownBy(() -> people.makeCommander("operator", first, departed, day1.plusDays(3), 0))
                .hasMessageContaining("вибула");
        assertThatThrownBy(() -> people.makeCommander("operator", first, attached, day1, 0))
                .hasMessageContaining("в іншому підрозділі");
        assertThat(count("commander_appointment")).isZero();
        assertThat(count("audit_log WHERE action = 'division.commander'")).isZero();

        // власна людина, придана до іншого підрозділу, командиром бути може
        people.makeCommander("operator", second, attached, day1, 0);
        assertThat(commanderOn(second, day1)).isEqualTo(attached);
    }

    @Test
    void pastAppointmentEndsBeforeTransferOrDeparture() {
        LocalDate day1 = TestWorkbooks.DAY1;
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long second = id("division", "name", "2 мр");
        long moved = newPerson(first, "Переведений Прохір");
        people.transfer("operator", moved, second, day1.plusDays(5));
        people.depart("operator", moved, day1.plusDays(10));

        people.makeCommander("operator", first, moved, day1, 0);

        assertThat(people.commanders(first)).extracting(PeopleService.Commander::endsOn)
                .containsExactly(day1.plusDays(4));
        // у новому підрозділі командування завершує вже вибуття
        people.makeCommander("operator", second, moved, day1.plusDays(5), 0);
        assertThat(people.commanders(second)).extracting(PeopleService.Commander::endsOn)
                .containsExactly(day1.plusDays(9));
    }

    @Test
    void staleExpectedCommanderIsRejected() {
        LocalDate day1 = TestWorkbooks.DAY1;
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long a = newPerson(first, "Перший Панас");
        long b = newPerson(first, "Другий Данило");
        people.makeCommander("operator", first, a, day1, 0);
        var before = jdbc.queryForList("SELECT * FROM commander_appointment");

        assertThatThrownBy(() -> people.makeCommander("operator", first, b, day1.plusDays(1), 0))
                .hasMessageContaining("змінив інший оператор");

        assertThat(jdbc.queryForList("SELECT * FROM commander_appointment")).isEqualTo(before);
        assertThat(count("audit_log WHERE action = 'division.commander'")).isEqualTo(1);
    }

    @Test
    void onlyOneOfTwoParallelAppointmentsSucceeds() throws Exception {
        LocalDate day1 = TestWorkbooks.DAY1;
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long a = newPerson(first, "Перший Панас");
        long b = newPerson(first, "Другий Данило");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection lock = dataSource.getConnection()) {
            // тримаємо рядок підрозділу, доки обидва запити не стануть у чергу
            lock.setAutoCommit(false);
            lock.createStatement().execute("SELECT id FROM division WHERE id = " + first + " FOR UPDATE");
            List<Future<?>> calls = List.of(
                    pool.submit(() -> people.makeCommander("operator", first, a, day1, 0)),
                    pool.submit(() -> people.makeCommander("operator", first, b, day1.plusDays(1), 0)));
            long deadline = System.currentTimeMillis() + 10_000;
            while (count("pg_stat_activity WHERE wait_event_type = 'Lock'") < 2) {
                assertThat(System.currentTimeMillis()).isLessThan(deadline);
                Thread.sleep(20);
            }
            lock.commit();

            List<String> errors = new ArrayList<>();
            for (Future<?> call : calls) {
                try {
                    call.get(10, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    errors.add(e.getCause().getMessage());
                }
            }
            assertThat(errors).singleElement().asString().contains("змінив інший оператор");
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("commander_appointment")).isEqualTo(1);
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    void adminWithoutOperatorRoleCannotAppointCommander() throws Exception {
        long first = id("division", "name", "1 мр");
        long person = id("person", "full_name", "Тестенко Тарас Тестович");
        int before = count("commander_appointment");

        mvc.perform(post("/people/commander").with(csrf()).param("division", String.valueOf(first))
                        .param("person", String.valueOf(person)).param("expected", String.valueOf(latest(first))))
                .andExpect(status().isForbidden());

        assertThat(count("commander_appointment")).isEqualTo(before);
    }

    @Test
    @WithMockUser(username = "operator", roles = "OPERATOR")
    void commanderHistoryIsShownOnDivisionPage() throws Exception {
        LocalDate day1 = TestWorkbooks.DAY1;
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long unknown = newPerson(first, "Давній Дем'ян");
        long a = newPerson(first, "Перший Панас");
        long b = newPerson(first, "Другий Данило");
        jdbc.update("INSERT INTO commander_appointment (division_id, person_id) VALUES (?, ?)", first, unknown);
        String page = page(first);
        assertThat(page).contains(": початок невідомий, триває").doesNotContain("/people/commander/cancel");

        people.makeCommander("operator", first, a, day1, latest(first));
        people.makeCommander("operator", first, b, day1.plusDays(9), latest(first));
        people.depart("operator", a, day1.plusDays(20));

        page = page(first);
        assertThat(page).contains("Дем&#39;ян: початок невідомий, по 30.11.2026",
                "Перший Панас: з 01.12.2026 по 09.12.2026",
                "Другий Данило: з 10.12.2026, триває");
        // скасувати можна лише найновіше
        assertThat(page.split("/people/commander/cancel", -1)).hasSize(2);
        assertThat(page).contains("name=\"appointment\" value=\"" + latest(first) + "\"");
    }

    @Test
    @WithMockUser(username = "operator", roles = "OPERATOR")
    void onlyLatestAppointmentWithKnownStartCanBeCancelled() throws Exception {
        LocalDate day1 = TestWorkbooks.DAY1;
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long a = newPerson(first, "Перший Панас");
        long b = newPerson(first, "Другий Данило");
        jdbc.update("INSERT INTO commander_appointment (division_id, person_id) VALUES (?, ?)", first, a);
        long unknown = latest(first);
        assertThatThrownBy(() -> people.cancelCommander("operator", unknown))
                .hasMessageContaining("без відомої дати");
        people.makeCommander("operator", first, b, day1, unknown);
        long last = latest(first);
        assertThatThrownBy(() -> people.cancelCommander("operator", unknown))
                .hasMessageContaining("пізніше призначення");

        mvc.perform(post("/people/commander/cancel").with(csrf()).param("division", String.valueOf(first))
                        .param("appointment", String.valueOf(last)))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("message"));

        assertThat(commanderOn(first, day1)).isEqualTo(a);
        assertThatThrownBy(() -> people.cancelCommander("operator", last))
                .hasMessageContaining("вже скасоване");
        assertThat(audit("division.commander.cancel")).containsExactly(tuple("operator", b, day1.toString(),
                "підрозділ " + first + ", командир " + b, "підрозділ " + first + ", командир " + a));
    }

    @Test
    void cancellingSuccessorDoesNotExtendCommandPastTransferOrDeparture() {
        LocalDate day1 = TestWorkbooks.DAY1;
        LocalDate leaves = day1.plusDays(20);
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long second = id("division", "name", "2 мр");
        long third = id("division", "name", "мп");
        long moved = newPerson(first, "Переведений Прохір");
        long gone = newPerson(third, "Вибулий Василь");
        long b = newPerson(first, "Другий Данило");
        long c = newPerson(third, "Третій Трохим");
        people.makeCommander("operator", first, moved, day1, 0);
        people.makeCommander("operator", first, b, day1.plusDays(9), latest(first));
        people.makeCommander("operator", third, gone, day1, 0);
        people.makeCommander("operator", third, c, day1.plusDays(9), latest(third));

        people.transfer("operator", moved, second, leaves);
        people.depart("operator", gone, leaves);
        // наступник лишається командиром, тож у журналі нічого не змінилося
        assertThat(audit("division.commander.end")).isEmpty();
        people.cancelCommander("operator", latest(first));
        people.cancelCommander("operator", latest(third));

        assertThat(commanderOn(first, leaves.minusDays(1))).isEqualTo(moved);
        assertThat(commanderOn(first, leaves)).isNull();
        assertThat(commanderOn(third, leaves.minusDays(1))).isEqualTo(gone);
        assertThat(commanderOn(third, leaves)).isNull();
    }

    @Test
    void transferAndDepartureEndCommand() {
        LocalDate today = LocalDate.now();
        LocalDate leaves = today.plusDays(10);
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long second = id("division", "name", "2 мр");
        long third = id("division", "name", "мп");
        long moved = newPerson(first, "Переведений Прохір");
        long gone = newPerson(third, "Вибулий Василь");
        // початок невідомий
        jdbc.update("INSERT INTO commander_appointment (division_id, person_id) VALUES (?, ?)", first, moved);
        people.makeCommander("operator", third, gone, leaves, 0);

        people.transfer("operator", moved, second, leaves);
        assertThat(commanderOn(first, today)).isEqualTo(moved);
        assertThat(commanderOn(first, leaves.minusDays(1))).isEqualTo(moved);
        assertThat(commanderOn(first, leaves)).isNull();
        assertThat(people.commanders(first)).extracting(PeopleService.Commander::endsOn)
                .containsExactly(leaves.minusDays(1));

        // призначення з дати вибуття видаляється
        people.depart("operator", gone, leaves);
        assertThat(people.commanders(third)).isEmpty();

        assertThat(audit("division.commander.end")).containsExactly(
                tuple("operator", moved, leaves.toString(),
                        "підрозділ " + first + ", командир " + moved, "підрозділ " + first + ", командир немає"),
                tuple("operator", gone, leaves.toString(),
                        "підрозділ " + third + ", командир " + gone, "підрозділ " + third + ", командир немає"));
    }

    @Test
    void appointmentStartingOnOrAfterTransferIsRemoved() {
        LocalDate day1 = TestWorkbooks.DAY1;
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long second = id("division", "name", "2 мр");
        long third = id("division", "name", "мп");
        long onDay = newPerson(first, "Переведений Прохір");
        long after = newPerson(third, "Пізніший Петро");
        people.makeCommander("operator", first, onDay, day1.plusDays(5), 0);
        people.makeCommander("operator", third, after, day1.plusDays(8), 0);

        people.transfer("operator", onDay, second, day1.plusDays(5));
        people.transfer("operator", after, second, day1.plusDays(5));

        assertThat(count("commander_appointment")).isZero();
        assertThat(count("audit_log WHERE action = 'division.commander.end'")).isEqualTo(2);
    }

    @Test
    void restoreAndCancelledTransferDoNotReturnCommand() {
        LocalDate day1 = TestWorkbooks.DAY1;
        LocalDate day10 = day1.plusDays(9);
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long second = id("division", "name", "2 мр");
        long third = id("division", "name", "мп");
        long moved = newPerson(first, "Переведений Прохір");
        long gone = newPerson(third, "Вибулий Василь");
        people.makeCommander("operator", first, moved, day1, 0);
        people.makeCommander("operator", third, gone, day1, 0);

        people.depart("operator", gone, day10);
        people.restore("operator", gone);
        assertThat(commanderOn(third, day10.minusDays(1))).isEqualTo(gone);
        assertThat(commanderOn(third, day10)).isNull();

        people.transfer("operator", moved, second, day10);
        people.makeCommander("operator", second, moved, day10.plusDays(1), 0);
        people.cancelTransfer("operator", jdbc.queryForObject("SELECT id FROM transfer", Long.class));

        assertThat(commanderOn(first, day10)).isNull();
        assertThat(people.commanders(second)).isEmpty();
        assertThat(audit("division.commander.end")).extracting(t -> t.toList().get(4))
                .contains("підрозділ " + second + ", командир немає");
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    void adminWithoutOperatorRoleCannotCancelCommander() throws Exception {
        jdbc.update("DELETE FROM commander_appointment");
        long first = id("division", "name", "1 мр");
        long person = id("person", "full_name", "Тестенко Тарас Тестович");
        jdbc.update("INSERT INTO commander_appointment (division_id, person_id, starts_on) VALUES (?, ?, ?)",
                first, person, TestWorkbooks.DAY1);

        mvc.perform(post("/people/commander/cancel").with(csrf()).param("division", String.valueOf(first))
                        .param("appointment", String.valueOf(latest(first))))
                .andExpect(status().isForbidden());

        assertThat(count("commander_appointment")).isEqualTo(1);
    }

    private String page(long division) throws Exception {
        return mvc.perform(get("/people").param("division", String.valueOf(division))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private List<org.assertj.core.groups.Tuple> audit(String action) {
        return jdbc.query("SELECT user_login, person_id, day, old_value, new_value FROM audit_log "
                        + "WHERE action = ? ORDER BY id",
                (rs, n) -> tuple(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5)),
                action);
    }

    private long newPerson(long division, String name) {
        people.add("operator", division, name, "солдат");
        return id("person", "full_name", name);
    }

    private long latest(long division) {
        return people.commanders(division).stream().findFirst().map(PeopleService.Commander::id).orElse(0L);
    }

    private Long commanderOn(long division, LocalDate day) {
        return jdbc.queryForObject("SELECT commander_on(?, ?)", Long.class, division, day);
    }

    private String text(LocalDate day) {
        return reports.generate(day, day).get(0).content();
    }

    private boolean cell(long division, long person, LocalDate day) {
        return sheets.rows(division, java.time.YearMonth.from(day)).stream()
                .filter(row -> row.personId() == person)
                .anyMatch(row -> row.cells().get(day.getDayOfMonth() - 1).active());
    }

    private Optional<SheetService.Row> row(long division, long person, YearMonth month) {
        return sheets.rows(division, month).stream().filter(row -> row.personId() == person).findFirst();
    }

    private long id(String table, String column, String value) {
        return jdbc.queryForObject("SELECT id FROM " + table + " WHERE " + column + " = ?", Long.class, value);
    }

    private int count(String from) {
        return jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
    }
}
