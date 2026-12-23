package org.ombr24.mb1.server.importer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(properties = "DB_PASSWORD=unused")
class ImportServiceIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

    @Autowired
    ImportService service;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void savesOnceAndDatabaseRejectsOverlappingAttachments(@TempDir Path dir) throws IOException {
        ImportData data = new ExcelImportParser().parse(TestWorkbooks.input(dir), TestWorkbooks.numbers(dir));

        service.save(data, Set.of("БД"), Map.of("1 мр", "командир роти"), Map.of());

        assertThat(count("person")).isEqualTo(3);
        assertThat(count("daily_assignment")).isEqualTo(8);
        assertThat(count("attachment")).isEqualTo(2);
        assertThat(count("report_number")).isEqualTo(2);
        assertThat(count("position WHERE in_70")).isEqualTo(1);
        assertThat(count("commander_appointment WHERE starts_on IS NULL AND ends_on IS NULL")).isEqualTo(2);
        // кожне призначення: командир із власного підрозділу, по одному на підрозділ
        assertThat(jdbc.queryForObject("""
                SELECT count(DISTINCT c.division_id) FROM commander_appointment c
                JOIN person p ON p.id = c.person_id AND p.home_division_id = c.division_id""", Long.class))
                .isEqualTo(2);

        assertThatThrownBy(() -> service.save(data, Set.of(), Map.of(), Map.of()))
                .hasMessageContaining("порожню базу");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO attachment (person_id, division_id, starts_on)
                SELECT person_id, division_id, starts_on + 5 FROM attachment WHERE ends_on IS NULL"""))
                .hasMessageContaining("attachment_no_overlap");
    }

    private long count(String from) {
        return jdbc.queryForObject("SELECT count(*) FROM " + from, Long.class);
    }
}
