package org.ombr24.mb1.server.importer;

import org.apache.poi.ss.usermodel.*;
import org.ombr24.mb1.server.importer.ImportData.*;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

/**
 * Читає input.xlsx і numbers.xlsx у тому ж форматі, що й консольна програма.
 * Усе, що не вдається зіставити однозначно, не вгадується, а потрапляє в {@link ImportData#issues()}.
 */
public class ExcelImportParser {

    static final String ATTACHED_SHEET = "оперативне підпорядкування";
    static final Set<String> SKIP_SHEETS = Set.of(
            "ПРИМІТКИ", "Управління", "Прикомандировані", "БРЕЗ", ATTACHED_SHEET);

    private static final int HEADER_ROW = 0;
    private static final int COMMANDER_ROW = 1;
    private static final int FIRST_DAY_COLUMN = 2;

    private final DataFormatter formatter = new DataFormatter();

    public ImportData parse(Path input, Path numbers) throws IOException {
        List<String> issues = new ArrayList<>();
        try (Workbook workbook = WorkbookFactory.create(input.toFile(), null, true);
             Workbook numbersBook = WorkbookFactory.create(numbers.toFile(), null, true)) {

            List<Sheet> sheets = new ArrayList<>();
            workbook.forEach(sheet -> {
                if (!SKIP_SHEETS.contains(sheet.getSheetName())) {
                    sheets.add(sheet);
                }
            });
            if (sheets.isEmpty()) {
                throw new IllegalStateException("У файлі немає листів підрозділів: " + input);
            }

            // Як і консольна програма, дати беремо з листа «1 мр» (або першого, якщо його немає)
            Sheet reference = workbook.getSheet("1 мр") != null ? workbook.getSheet("1 мр") : sheets.get(0);
            SortedMap<Integer, LocalDate> dates = readDates(reference);
            if (dates.isEmpty()) {
                throw new IllegalStateException("У заголовку листа «" + reference.getSheetName() + "» немає дат");
            }

            List<String> divisions = sheets.stream().map(Sheet::getSheetName).toList();
            Map<PersonKey, PersonRow> persons = new LinkedHashMap<>();
            for (Sheet sheet : sheets) {
                readDivision(sheet, dates, persons, issues);
            }

            LocalDate lastDataDate = persons.values().stream()
                    .flatMap(p -> p.positions().keySet().stream())
                    .max(Comparator.naturalOrder())
                    .orElse(null);
            List<AttachmentRow> attachments = readAttachments(
                    workbook.getSheet(ATTACHED_SHEET), dates, divisions, persons, lastDataDate, issues);

            return new ImportData(divisions, List.copyOf(persons.values()), attachments,
                    readReportNumbers(numbersBook.getSheetAt(0), divisions, issues), issues);
        }
    }

    private SortedMap<Integer, LocalDate> readDates(Sheet sheet) {
        SortedMap<Integer, LocalDate> dates = new TreeMap<>();
        Row header = sheet.getRow(HEADER_ROW);
        if (header != null) {
            for (Cell cell : header) {
                LocalDate date = dateOf(cell);
                if (cell.getColumnIndex() >= FIRST_DAY_COLUMN && date != null) {
                    dates.put(cell.getColumnIndex(), date);
                }
            }
        }
        return dates;
    }

    private void readDivision(Sheet sheet, SortedMap<Integer, LocalDate> dates,
                              Map<PersonKey, PersonRow> persons, List<String> issues) {
        String division = sheet.getSheetName();
        SortedMap<Integer, LocalDate> own = readDates(sheet);
        if (!own.isEmpty() && !own.equals(dates)) {
            issues.add("Лист «" + division + "»: дати в заголовку відрізняються, лист НЕ імпортовано");
            return;
        }

        Set<PersonKey> duplicates = new HashSet<>();
        for (Row row : sheet) {
            if (row.getRowNum() == HEADER_ROW) {
                continue;
            }
            String rank = text(row, 0);
            String name = text(row, 1);
            if (rank.isEmpty() && name.isEmpty()) {
                continue;
            }
            String where = "Лист «" + division + "», рядок " + (row.getRowNum() + 1) + ": ";
            if (rank.isEmpty() || name.isEmpty()) {
                issues.add(where + "немає звання або ПІБ, рядок пропущено");
                continue;
            }

            Map<LocalDate, String> positions = new TreeMap<>();
            dates.forEach((column, date) -> {
                String code = text(row, column);
                if (!code.isEmpty()) {
                    positions.put(date, code);
                }
            });

            PersonKey key = new PersonKey(division, name);
            PersonRow person = new PersonRow(key, rank, row.getRowNum() == COMMANDER_ROW, positions);
            if (duplicates.contains(key) || persons.putIfAbsent(key, person) != null) {
                persons.remove(key);
                duplicates.add(key);
                issues.add(where + "«" + name + "» повторюється в підрозділі, жоден із цих рядків не імпортовано");
            }
        }
    }

    private List<AttachmentRow> readAttachments(Sheet sheet, SortedMap<Integer, LocalDate> dates,
                                                List<String> divisions, Map<PersonKey, PersonRow> persons,
                                                LocalDate lastDataDate, List<String> issues) {
        if (sheet == null) {
            issues.add("Немає листа «" + ATTACHED_SHEET + "», придання не імпортовано");
            return List.of();
        }

        // людина -> дата -> куди придана
        Map<PersonKey, SortedMap<LocalDate, String>> byPerson = new LinkedHashMap<>();
        for (Row row : sheet) {
            if (row.getRowNum() == HEADER_ROW) {
                continue;
            }
            String from = text(row, 0);
            String name = text(row, 1);
            if (name.isEmpty()) {
                continue;
            }
            String where = "Придання, рядок " + (row.getRowNum() + 1) + " («" + name + "»): ";

            List<PersonKey> found = persons.keySet().stream().filter(k -> k.name().equals(name)).toList();
            if (found.size() > 1) {
                found = found.stream().filter(k -> k.division().equals(from)).toList();
            }
            if (found.size() != 1) {
                issues.add(where + "не вдалося однозначно знайти людину, рядок пропущено");
                continue;
            }
            PersonKey person = found.get(0);

            dates.forEach((column, date) -> {
                String to = text(row, column);
                if (to.isEmpty()) {
                    return;
                }
                if (!divisions.contains(to)) {
                    issues.add(where + "невідомий підрозділ «" + to + "» на " + date);
                    return;
                }
                String previous = byPerson.computeIfAbsent(person, k -> new TreeMap<>()).put(date, to);
                if (previous != null && !previous.equals(to)) {
                    issues.add(where + "два різні придання на " + date + ", взято «" + to + "»");
                }
            });
        }

        List<AttachmentRow> result = new ArrayList<>();
        byPerson.forEach((person, days) -> addPeriods(result, person, days, lastDataDate));
        return result;
    }

    /** Склеює сусідні дні в періоди; період, що триває до кінця даних, лишається відкритим. */
    private void addPeriods(List<AttachmentRow> result, PersonKey person,
                            SortedMap<LocalDate, String> days, LocalDate lastDataDate) {
        LocalDate start = null;
        LocalDate end = null;
        String target = null;
        for (var day : days.entrySet()) {
            if (target != null && target.equals(day.getValue()) && end.plusDays(1).equals(day.getKey())) {
                end = day.getKey();
                continue;
            }
            if (target != null) {
                result.add(new AttachmentRow(person, target, start, end));
            }
            start = end = day.getKey();
            target = day.getValue();
        }
        if (target != null) {
            boolean open = lastDataDate != null && !end.isBefore(lastDataDate);
            result.add(new AttachmentRow(person, target, start, open ? null : end));
        }
    }

    private List<ReportNumberRow> readReportNumbers(Sheet sheet, List<String> divisions, List<String> issues) {
        Map<String, ReportNumberRow> rows = new LinkedHashMap<>();
        for (Row row : sheet) {
            String number = text(row, 0);
            LocalDate date = dateOf(row.getCell(1));
            String division = text(row, 2);
            if (date == null) {
                continue; // заголовок або порожній рядок
            }
            String where = "Номери звітів, рядок " + (row.getRowNum() + 1) + ": ";
            if (number.isEmpty() || !divisions.contains(division)) {
                issues.add(where + "немає номера або невідомий підрозділ «" + division + "»");
                continue;
            }
            // Консольна програма бере перший збіг, тому й тут лишаємо перший
            if (rows.putIfAbsent(division + "|" + date, new ReportNumberRow(division, date, number)) != null) {
                issues.add(where + "другий номер для «" + division + "» на " + date + ", взято перший");
            }
        }
        return List.copyOf(rows.values());
    }

    private static LocalDate dateOf(Cell cell) {
        if (cell == null) {
            return null;
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return type == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)
                ? cell.getLocalDateTimeCellValue().toLocalDate()
                : null;
    }

    private String text(Row row, int column) {
        Cell cell = row.getCell(column);
        if (cell == null) {
            return "";
        }
        if (cell.getCellType() == CellType.FORMULA && cell.getCachedFormulaResultType() == CellType.STRING) {
            return cell.getStringCellValue().strip().replaceAll("\\s+", " ");
        }
        if (cell.getCellType() == CellType.FORMULA && cell.getCachedFormulaResultType() == CellType.NUMERIC) {
            return formatter.formatRawCellContents(cell.getNumericCellValue(),
                    cell.getCellStyle().getDataFormat(), cell.getCellStyle().getDataFormatString());
        }
        return formatter.formatCellValue(cell).strip().replaceAll("\\s+", " ");
    }
}
