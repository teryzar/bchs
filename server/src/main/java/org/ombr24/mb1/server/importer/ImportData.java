package org.ombr24.mb1.server.importer;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Дані, прочитані з Excel і вже перевірені: їх можна записувати в базу без додаткового зіставлення. */
public record ImportData(
        List<String> divisions,
        List<PersonRow> persons,
        List<AttachmentRow> attachments,
        List<ReportNumberRow> reportNumbers,
        List<String> issues) {

    /** Людину визначає пара «підрозділ + ПІБ». */
    public record PersonKey(String division, String name) {
    }

    public record PersonRow(PersonKey key, String rank, boolean commander, Map<LocalDate, String> positions) {
    }

    public record AttachmentRow(PersonKey person, String toDivision, LocalDate startsOn, LocalDate endsOn) {
    }

    public record ReportNumberRow(String division, LocalDate date, String number) {
    }
}
