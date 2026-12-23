package org.ombr24.mb1.server.importer;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

/** Вигадані дані у форматі справжніх файлів. */
public final class TestWorkbooks {

    public static final LocalDate DAY1 = LocalDate.of(2026, 12, 1);

    public static Path input(Path dir) throws IOException {
        try (Workbook book = new XSSFWorkbook()) {
            Object[] header = {"Звання", "ПІБ", DAY1, DAY1.plusDays(1), DAY1.plusDays(2)};
            sheet(book, "1 мр", header,
                    new Object[]{"капітан", "Тестенко Тарас Тестович", 30, 30, 30},
                    new Object[]{"солдат", "Прикладний  Петро Петрович", "БД", "БД", "КП"},
                    new Object[]{"солдат", "Дубльований Дмитро", "КП", "", ""},
                    new Object[]{"солдат", "Дубльований Дмитро", "КП", "", ""});
            sheet(book, "2 мр", header,
                    new Object[]{"лейтенант", "Зразковий Захар Захарович", "КП", "КП", ""});
            sheet(book, "БРЕЗ", header, new Object[]{"солдат", "Пропущений Павло", 30, 30, 30});
            sheet(book, ExcelImportParser.ATTACHED_SHEET, new Object[]{"Звідки", "ПІБ"},
                    new Object[]{"1 мр", "Прикладний Петро Петрович", "", "2 мр", "2 мр"},
                    new Object[]{"2 мр", "Зразковий Захар Захарович", "1 мр", "", ""},
                    new Object[]{"2 мр", "Невідомий Наум", "1 мр", "", ""});
            return write(book, dir.resolve("1.xlsx"));
        }
    }

    static Path numbers(Path dir) throws IOException {
        try (Workbook book = new XSSFWorkbook()) {
            sheet(book, "номери", new Object[]{"Номер", "Дата", "Підрозділ"},
                    new Object[]{"15", DAY1, "1 мр"},
                    new Object[]{"16", DAY1, "1 мр"},
                    new Object[]{"17", DAY1, "2 мр"});
            return write(book, dir.resolve("numbers.xlsx"));
        }
    }

    /**
     * Чисті дані (без спірних рядків) для порівняння з консольною програмою.
     * Еталонні файли в resources/golden зроблені нею з цих самих даних.
     */
    public static void golden(Path dir) throws IOException {
        Object[] header = {"Звання", "ПІБ", DAY1, DAY1.plusDays(1)};
        try (Workbook book = new XSSFWorkbook()) {
            sheet(book, "1 мр", header,
                    new Object[]{"капітан", "Тестенко Тарас Тестович", 30, "БД"},
                    new Object[]{"солдат", "Прикладний Петро Петрович", "Спектра", "КП"},
                    new Object[]{"солдат", "Одинак", "БД", "30"},
                    new Object[]{"сержант", "Вигаданий Віктор", "КП", ""});
            sheet(book, "2 мр", header,
                    new Object[]{"лейтенант", "Зразковий Захар Захарович", "КП", "30"},
                    new Object[]{"солдат", "Умовний Устим Устимович", "Самсунг", "Самсунг"});
            sheet(book, "вз", header,
                    new Object[]{"старшина", "Макетний Макар Макарович", "БД", "БД"});
            sheet(book, "мп", header,
                    new Object[]{"майор", "Шаблонний Шерлок", "", ""});
            sheet(book, ExcelImportParser.ATTACHED_SHEET, new Object[]{"Звідки", "ПІБ"},
                    new Object[]{"вз", "Макетний Макар Макарович", "мп", "мп"},
                    new Object[]{"1 мр", "Прикладний Петро Петрович", "мп", ""},
                    new Object[]{"2 мр", "Умовний Устим Устимович", "мп", "1 мр"},
                    new Object[]{"1 мр", "Одинак", "2 мр", "2 мр"});
            write(book, dir.resolve("1.xlsx"));
        }
        try (Workbook book = new XSSFWorkbook()) {
            java.util.List<Object[]> rows = new java.util.ArrayList<>();
            rows.add(new Object[]{"Номер", "Дата", "Підрозділ"});
            int number = 100;
            for (LocalDate day : new LocalDate[]{DAY1, DAY1.plusDays(1)}) {
                for (String division : new String[]{"1 мр", "2 мр", "вз", "мп"}) {
                    rows.add(new Object[]{String.valueOf(number++), day, division});
                }
            }
            sheet(book, "номери", rows.toArray(Object[][]::new));
            write(book, dir.resolve("numbers.xlsx"));
        }
        Files.writeString(dir.resolve("positions70.txt"), "БД\nСпектра\nСамсунг\n");
        Files.writeString(dir.resolve("positions100.txt"), "КП\n");
        Files.writeString(dir.resolve("commanders.txt"),
                "1 мр: командир 1 роти\n2 мр: командир 2 роти\nмп: начальник пункту\n");
    }

    private static void sheet(Workbook book, String name, Object[]... rows) {
        CellStyle dateStyle = book.createCellStyle();
        dateStyle.setDataFormat(book.createDataFormat().getFormat("dd.mm.yyyy"));
        Sheet sheet = book.createSheet(name);
        for (int r = 0; r < rows.length; r++) {
            Row row = sheet.createRow(r);
            for (int c = 0; c < rows[r].length; c++) {
                Cell cell = row.createCell(c);
                switch (rows[r][c]) {
                    case LocalDate date -> {
                        cell.setCellValue(date);
                        cell.setCellStyle(dateStyle);
                    }
                    case Integer number -> cell.setCellValue(number);
                    case Object value -> cell.setCellValue(value.toString());
                }
            }
        }
    }

    private static Path write(Workbook book, Path path) throws IOException {
        try (OutputStream out = Files.newOutputStream(path)) {
            book.write(out);
        }
        return path;
    }
}
