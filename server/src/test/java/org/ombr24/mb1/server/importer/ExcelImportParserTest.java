package org.ombr24.mb1.server.importer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ombr24.mb1.server.importer.ImportData.*;

import java.io.IOException;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.ombr24.mb1.server.importer.TestWorkbooks.DAY1;

class ExcelImportParserTest {

    @TempDir
    Path dir;
    ImportData data;

    @BeforeEach
    void parse() throws IOException {
        data = new ExcelImportParser().parse(TestWorkbooks.input(dir), TestWorkbooks.numbers(dir));
    }

    @Test
    void readsPeopleAndPositionsSkippingServiceSheets() {
        assertThat(data.divisions()).containsExactly("1 мр", "2 мр");
        assertThat(data.persons()).extracting(p -> p.key().name()).containsExactly(
                "Тестенко Тарас Тестович", "Прикладний Петро Петрович", "Зразковий Захар Захарович");
        PersonRow commander = data.persons().get(0);
        assertThat(commander.commander()).isTrue();
        assertThat(commander.positions()).containsEntry(DAY1, "30").hasSize(3);
        assertThat(data.persons().get(2).positions()).hasSize(2);
    }

    @Test
    void mergesDaysIntoAttachmentPeriods() {
        assertThat(data.attachments()).containsExactly(
                new AttachmentRow(new PersonKey("1 мр", "Прикладний Петро Петрович"), "2 мр", DAY1.plusDays(1), null),
                new AttachmentRow(new PersonKey("2 мр", "Зразковий Захар Захарович"), "1 мр", DAY1, DAY1));
    }

    @Test
    void reportsDoubtfulRowsInsteadOfGuessing() {
        assertThat(data.reportNumbers()).extracting(ReportNumberRow::number).containsExactly("15", "17");
        assertThat(data.issues()).hasSize(3)
                .anyMatch(i -> i.contains("Дубльований"))
                .anyMatch(i -> i.contains("Невідомий"))
                .anyMatch(i -> i.contains("другий номер"));
    }
}
