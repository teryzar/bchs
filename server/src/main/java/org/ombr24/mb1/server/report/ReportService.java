package org.ombr24.mb1.server.report;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Predicate;

/**
 * Формує звіти з бази. Вміст файлів має збігатися з тим, що робила консольна програма,
 * включно з порядком рядків і CRLF.
 */
@Service
public class ReportService {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final String EOL = "\r\n";

    private final JdbcClient jdbc;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    public ReportService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Людина у звіті. addedFrom != null означає, що вона придана. */
    record Unit(String division, String homeDivision, String rank, String fullName, String code,
                boolean in70, boolean tz, String addedFrom) {
    }

    record Header(String title, String reporter, String rank, String name) {
    }

    // Порядок полів визначає порядок у JSON; порожні (null) поля Gson пропускає
    record DivisionJson(String division, String reportDate,
                        List<String> list1, List<String> list2, List<String> list3,
                        List<String> list4, List<String> list5, List<String> list6,
                        String position, String rank, String name, String number, String reporter) {
    }

    /**
     * Формує файли за всі дати діапазону і зберігає їх копії.
     * Якщо хоч за одну дату чогось бракує, не зберігається нічого.
     */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public List<ReportFile> generate(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("Початкова дата не може бути більшою за кінцеву");
        }
        List<ReportFile> files = new ArrayList<>();
        from.datesUntil(to.plusDays(1)).forEach(day -> files.addAll(generateDay(day)));
        for (ReportFile file : files) {
            jdbc.sql("INSERT INTO generated_report (report_date, file_name, content) VALUES (?, ?, ?)")
                    .params(file.date(), file.name(), file.content())
                    .update();
        }
        return files;
    }

    private List<ReportFile> generateDay(LocalDate day) {
        String date = DATE.format(day);
        SortedMap<String, List<Unit>> byDivision = group(loadUnits(day));
        if (byDivision.isEmpty()) {
            throw new IllegalStateException("Немає даних на " + date);
        }

        Map<String, String> numbers = loadNumbers(day);
        List<String> missing = byDivision.keySet().stream().filter(d -> !numbers.containsKey(d)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "Немає номера звіту на " + date + " для підрозділів: " + String.join(", ", missing));
        }

        Map<String, Header> headers = loadHeaders(day);
        StringBuilder text = new StringBuilder();
        List<ReportFile> files = new ArrayList<>();

        byDivision.forEach((division, units) -> {
            List<Unit> own = units.stream().filter(u -> u.addedFrom() == null).toList();
            List<Unit> added = units.stream().filter(u -> u.addedFrom() != null).toList();

            Predicate<Unit> on70 = Unit::in70;
            Predicate<Unit> on30 = u -> "30".equals(u.code());
            Predicate<Unit> on100 = on30.negate();

            List<String> list1 = format(own, on70, true);
            List<String> list2 = format(added, on70, true);
            List<String> list3 = format(own, on100, false);
            List<String> list4 = format(added, on100, false);
            List<String> list5 = format(own, on30, false);
            List<String> list6 = format(added, on30, false);

            line(text, division);
            section(text, "На 70:", list1, list2);
            section(text, "На 100:", list3, list4);
            section(text, "На 30:", list5, list6);
            line(text, "_____________________________________________________");
            line(text, "");

            Header header = headers.get(division);
            DivisionJson json = new DivisionJson(division, date, list1, list2, list3, list4, list5, list6,
                    header.title(), header.rank(), header.name(), numbers.get(division), header.reporter());
            files.add(new ReportFile(day, date + "_" + division + ".json", gson.toJson(json)));
        });

        files.add(0, new ReportFile(day, date + ".txt", text.toString()));
        return files;
    }

    /**
     * Свої люди йдуть у порядку внесення. Придані додаються після них, згруповані за рідним підрозділом
     * у порядку HashMap: саме так їх розташовувала консольна програма.
     */
    private SortedMap<String, List<Unit>> group(List<Unit> units) {
        SortedMap<String, List<Unit>> result = new TreeMap<>();
        Map<String, List<Unit>> addedByHome = new HashMap<>();
        for (Unit unit : units) {
            if (unit.addedFrom() == null) {
                result.computeIfAbsent(unit.division(), k -> new ArrayList<>()).add(unit);
            } else {
                addedByHome.computeIfAbsent(unit.homeDivision(), k -> new ArrayList<>()).add(unit);
            }
        }
        addedByHome.values().forEach(list -> list.forEach(
                unit -> result.computeIfAbsent(unit.division(), k -> new ArrayList<>()).add(unit)));
        return result;
    }

    private List<Unit> loadUnits(LocalDate day) {
        return jdbc.sql("""
                        SELECT coalesce(target.name, home.name) AS division,
                               home.name                        AS home_division,
                               a.rank_snapshot                  AS rank,
                               p.full_name,
                               a.position_code                  AS code,
                               pos.in_70                        AS in70,
                               pos.is_tz                        AS tz,
                               CASE WHEN att.id IS NOT NULL THEN home.name END AS added_from
                        FROM daily_assignment a
                        JOIN person p ON p.id = a.person_id
                        JOIN division home ON home.id = home_division(p.id, a.day)
                        JOIN position pos ON pos.code = a.position_code
                        LEFT JOIN attachment att ON att.person_id = p.id
                             AND att.starts_on <= a.day AND (att.ends_on IS NULL OR att.ends_on >= a.day)
                        LEFT JOIN division target ON target.id = att.division_id
                        WHERE a.day = ? AND (p.departed_on IS NULL OR p.departed_on > a.day)
                        ORDER BY p.id
                        """)
                .param(day)
                .query(Unit.class)
                .list();
    }

    private Map<String, String> loadNumbers(LocalDate day) {
        Map<String, String> numbers = new HashMap<>();
        jdbc.sql("""
                        SELECT d.name, r.number FROM report_number r
                        JOIN division d ON d.id = r.division_id
                        WHERE r.report_date = ?""")
                .param(day)
                .query(rs -> {
                    numbers.put(rs.getString("name"), rs.getString("number"));
                });
        return numbers;
    }

    private Map<String, Header> loadHeaders(LocalDate day) {
        Map<String, Header> headers = new HashMap<>();
        jdbc.sql("""
                        SELECT d.name, d.commander_title, d.reporter_title,
                               coalesce(a.rank_snapshot, c.rank) AS rank, c.full_name
                        FROM division d
                        LEFT JOIN person c ON c.id = commander_on(d.id, :day)
                        LEFT JOIN daily_assignment a ON a.person_id = c.id AND a.day = :day""")
                .param("day", day)
                .query(rs -> {
                    headers.put(rs.getString("name"), new Header(
                            rs.getString("commander_title"), rs.getString("reporter_title"),
                            rs.getString("rank"), shortName(rs.getString("full_name"))));
                });
        return headers;
    }

    /** «Прізвище Ім'я ...» → «Ім'я ПРІЗВИЩЕ». */
    private static String shortName(String fullName) {
        if (fullName == null) {
            return null;
        }
        String[] parts = fullName.strip().split("\\s+");
        return parts.length < 2 ? fullName : parts[1] + " " + parts[0].toUpperCase();
    }

    private static List<String> format(List<Unit> units, Predicate<Unit> filter, boolean withPosition) {
        return units.stream().filter(filter).map(unit -> format(unit, withPosition)).toList();
    }

    private static String format(Unit unit, boolean withPosition) {
        String[] parts = unit.fullName().split(" ");
        StringBuilder result = new StringBuilder(unit.rank()).append(' ').append(parts[0].toUpperCase()).append(' ');
        result.append(String.join(" ", Arrays.copyOfRange(parts, 1, parts.length)));
        if (withPosition) {
            result.append(' ').append(unit.tz() ? "(ТЗ «" : "(БП «").append(unit.code()).append("»)");
        }
        if (unit.addedFrom() != null) {
            result.append(" (").append(unit.addedFrom()).append(')');
        }
        return result.append(';').toString();
    }

    private static void section(StringBuilder text, String title, List<String> own, List<String> added) {
        line(text, title);
        line(text, "Особовий склад підрозділу:");
        own.forEach(row -> line(text, row));
        line(text, "Приданий особовий склад (в оперативне підпорядкування):");
        added.forEach(row -> line(text, row));
        line(text, "");
    }

    private static void line(StringBuilder text, String value) {
        text.append(value).append(EOL);
    }
}
