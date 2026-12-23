package org.ombr24.mb1.server.report;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ombr24.mb1.server.importer.ExcelImportParser;
import org.ombr24.mb1.server.importer.ImportData;
import org.ombr24.mb1.server.importer.ImportService;
import org.ombr24.mb1.server.importer.TestWorkbooks;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(properties = "DB_PASSWORD=unused")
class ReportServiceIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

    @Autowired
    ImportService importService;
    @Autowired
    ReportService reportService;
    @Autowired
    JdbcTemplate jdbc;

    // Імпорт працює лише в порожню базу
    @BeforeEach
    void freshData(@TempDir Path dir) throws Exception {
        jdbc.execute("TRUNCATE division, person, position, generated_report, audit_log RESTART IDENTITY CASCADE");
        TestWorkbooks.golden(dir);
        ImportData data = new ExcelImportParser().parse(dir.resolve("1.xlsx"), dir.resolve("numbers.xlsx"));
        assertThat(data.issues()).isEmpty();
        importService.save(data, Set.of("БД", "Спектра", "Самсунг"),
                Map.of("1 мр", "командир 1 роти", "2 мр", "командир 2 роти", "мп", "начальник пункту"),
                Map.of("1 мр", "командира 1 мр", "2 мр", "командира 2 мр", "вз", "командира вз",
                        "мп", "начальника мп"));
    }

    @Test
    void producesSameFilesAsConsoleProgram() throws Exception {
        LocalDate day1 = TestWorkbooks.DAY1;

        List<ReportFile> files = reportService.generate(day1, day1.plusDays(1));

        Path golden = Path.of(getClass().getResource("/golden").toURI());
        try (var expected = Files.list(golden)) {
            assertThat(files).extracting(ReportFile::name).containsExactlyInAnyOrderElementsOf(
                    expected.map(p -> p.getFileName().toString()).toList());
        }
        for (ReportFile file : files) {
            assertThat(file.content()).as(file.name())
                    .isEqualTo(Files.readString(golden.resolve(file.name()), StandardCharsets.UTF_8));
        }
        assertThat(stored()).isEqualTo(files.size());

        // Без номера звіту на другий день не зберігається нічого, навіть за перший
        jdbc.update("DELETE FROM report_number WHERE report_date = ?", day1.plusDays(1));
        assertThatThrownBy(() -> reportService.generate(day1, day1.plusDays(1)))
                .hasMessageContaining("Немає номера звіту");
        assertThat(stored()).isEqualTo(files.size());
    }

    @Test
    void reportShowsCommanderOfReportDate() {
        LocalDate day1 = TestWorkbooks.DAY1;
        appoint("1 мр", newPerson("1 мр", "Вигаданий Назар", "сержант"), day1.plusDays(1));

        List<ReportFile> files = reportService.generate(day1, day1.plusDays(1));

        assertThat(header(files, day1)).containsEntry("rank", "капітан").containsEntry("name", "Тарас ТЕСТЕНКО");
        assertThat(header(files, day1.plusDays(1)))
                .containsEntry("rank", "сержант").containsEntry("name", "Назар ВИГАДАНИЙ");
    }

    @Test
    void reportWithoutCommanderOnDateHasNoRankAndName() {
        LocalDate day1 = TestWorkbooks.DAY1;
        jdbc.update("UPDATE commander_appointment SET ends_on = ? "
                + "WHERE division_id = (SELECT id FROM division WHERE name = '1 мр')", day1);

        List<ReportFile> files = reportService.generate(day1, day1.plusDays(1));

        assertThat(header(files, day1)).containsEntry("name", "Тарас ТЕСТЕНКО");
        assertThat(header(files, day1.plusDays(1))).doesNotContainKeys("rank", "name")
                .containsEntry("position", "командир 1 роти")
                .containsEntry("reporter", "командира 1 мр");
    }

    @Test
    void commanderChangeKeepsStoredReports() {
        LocalDate day1 = TestWorkbooks.DAY1;
        reportService.generate(day1, day1);
        List<Map<String, Object>> before = storedRows();

        appoint("1 мр", newPerson("1 мр", "Вигаданий Назар", "сержант"), day1);
        assertThat(storedRows()).isEqualTo(before);

        // Повторне формування додає нові рядки, а подані раніше лишає як були
        List<ReportFile> again = reportService.generate(day1, day1);
        assertThat(header(again, day1)).containsEntry("name", "Назар ВИГАДАНИЙ");
        assertThat(storedRows()).hasSize(before.size() * 2).startsWith(before.toArray(Map[]::new));
    }

    private long newPerson(String division, String fullName, String rank) {
        return jdbc.queryForObject("INSERT INTO person (full_name, rank, home_division_id) "
                + "SELECT ?, ?, id FROM division WHERE name = ? RETURNING id", Long.class, fullName, rank, division);
    }

    private void appoint(String division, long person, LocalDate from) {
        jdbc.update("INSERT INTO commander_appointment (division_id, person_id, starts_on) "
                + "SELECT id, ?, ? FROM division WHERE name = ?", person, from, division);
    }

    /** JSON-файл підрозділу «1 мр» на дату. */
    private static Map<String, Object> header(List<ReportFile> files, LocalDate day) {
        ReportFile file = files.stream()
                .filter(f -> f.date().equals(day) && f.name().endsWith("_1 мр.json"))
                .findFirst().orElseThrow();
        return new Gson().fromJson(file.content(), new TypeToken<Map<String, Object>>() {
        }.getType());
    }

    private List<Map<String, Object>> storedRows() {
        return jdbc.queryForList("SELECT * FROM generated_report ORDER BY id");
    }

    private int stored() {
        return jdbc.queryForObject("SELECT count(*) FROM generated_report", Integer.class);
    }
}
