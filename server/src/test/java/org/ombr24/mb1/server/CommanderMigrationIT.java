package org.ombr24.mb1.server;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Перенесення наявних командирів у commander_appointment: база версії 4 з вигаданими даними. */
@Testcontainers
class CommanderMigrationIT {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

    private JdbcTemplate jdbc;

    @Test
    void movesCommandersAndFindsCommanderByDay() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).target("4").load().migrate();

        long first = division("1 мр");
        long second = division("2 мр");
        long empty = division("вз");
        long staying = commander(first, "Тестенко Тарас Тестович");
        long leaving = commander(second, "Зразковий Захар Захарович");
        // Минуле переведення й переведення в той самий підрозділ командування не завершують.
        transfer(staying, -10, second);
        transfer(staying, 5, first);
        // З двох запланованих переведень береться найближче.
        transfer(leaving, 30, first);
        transfer(leaving, 10, empty);
        LocalDate today = jdbc.queryForObject("SELECT current_date", LocalDate.class);

        Flyway.configure().dataSource(source).load().migrate();

        assertThat(count("commander_appointment")).isEqualTo(2);
        assertThat(count("commander_appointment WHERE division_id = " + empty)).isZero();
        assertThat(count("commander_appointment WHERE starts_on IS NULL")).isEqualTo(2);
        assertThat(endsOn(first)).isNull();
        assertThat(endsOn(second)).isEqualTo(today.plusDays(9));

        assertThat(commanderOn(first, today.minusYears(10))).isEqualTo(staying);
        assertThat(commanderOn(second, today.plusDays(9))).isEqualTo(leaving);
        assertThat(commanderOn(second, today.plusDays(10))).isNull();
        assertThat(commanderOn(empty, today)).isNull();

        // Єдине призначення з відомим початком.
        appoint(empty, staying, today, null);
        assertThat(commanderOn(empty, today.minusDays(1))).isNull();
        assertThat(commanderOn(empty, today)).isEqualTo(staying);

        // Пізніше призначення після запису з невідомим початком; після його кінця попередник не повертається.
        appoint(first, leaving, today, today.plusDays(3));
        assertThat(commanderOn(first, today.minusDays(1))).isEqualTo(staying);
        assertThat(commanderOn(first, today)).isEqualTo(leaving);
        assertThat(commanderOn(first, today.plusDays(3))).isEqualTo(leaving);
        assertThat(commanderOn(first, today.plusDays(4))).isNull();

        assertThatThrownBy(() -> appoint(first, staying, null, null))
                .hasMessageContaining("commander_appointment_division_id_starts_on_key");
        assertThatThrownBy(() -> appoint(first, staying, today, null))
                .hasMessageContaining("commander_appointment_division_id_starts_on_key");
        assertThatThrownBy(() -> appoint(second, staying, today, today.minusDays(1)))
                .hasMessageContaining("commander_appointment_check");
    }

    private long division(String name) {
        return jdbc.queryForObject("INSERT INTO division (name) VALUES (?) RETURNING id", Long.class, name);
    }

    private long commander(long division, String name) {
        long person = jdbc.queryForObject(
                "INSERT INTO person (full_name, rank, home_division_id) VALUES (?, 'капітан', ?) RETURNING id",
                Long.class, name, division);
        jdbc.update("UPDATE division SET commander_person_id = ? WHERE id = ?", person, division);
        return person;
    }

    private void transfer(long person, int daysFromToday, long division) {
        jdbc.update("INSERT INTO transfer (person_id, from_day, division_id) VALUES (?, current_date + ?, ?)",
                person, daysFromToday, division);
    }

    private void appoint(long division, long person, LocalDate startsOn, LocalDate endsOn) {
        jdbc.update("INSERT INTO commander_appointment (division_id, person_id, starts_on, ends_on) VALUES (?, ?, ?, ?)",
                division, person, startsOn, endsOn);
    }

    private LocalDate endsOn(long division) {
        return jdbc.queryForObject("SELECT ends_on FROM commander_appointment WHERE division_id = ?",
                LocalDate.class, division);
    }

    private Long commanderOn(long division, LocalDate day) {
        return jdbc.queryForObject("SELECT commander_on(?, ?)", Long.class, division, day);
    }

    private long count(String from) {
        return jdbc.queryForObject("SELECT count(*) FROM " + from, Long.class);
    }
}
