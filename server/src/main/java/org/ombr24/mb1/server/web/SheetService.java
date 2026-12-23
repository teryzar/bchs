package org.ombr24.mb1.server.web;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/** Таблиця «людина × дні» одного підрозділу за місяць. */
@Service
public class SheetService {

    private final JdbcClient jdbc;
    private final AuditLog audit;

    public SheetService(JdbcClient jdbc, AuditLog audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public record Division(long id, String name) {
    }

    public record Cell(LocalDate day, String code, boolean active, String note, boolean attachment) {
    }

    public record Row(long personId, String rank, String name, boolean attachedHere, List<Cell> cells) {
    }

    record PersonRecord(long id, String rank, String fullName, long firstDivisionId, LocalDate departedOn) {
    }

    record Move(long personId, LocalDate fromDay, long divisionId) {
    }

    record Period(long personId, long divisionId, String divisionName, LocalDate startsOn, LocalDate endsOn) {
        boolean covers(LocalDate day) {
            return !day.isBefore(startsOn) && (endsOn == null || !day.isAfter(endsOn));
        }
    }

    record Value(long personId, LocalDate day, String code) {
    }

    public enum Status { SAVED, CONFLICT, UNKNOWN_CODE, UNAVAILABLE }

    /** current — те, що зараз у базі. */
    public record Result(Status status, String current) {
    }

    public List<Division> divisions() {
        return jdbc.sql("SELECT id, name FROM division ORDER BY name").query(Division.class).list();
    }

    public YearMonth latestMonth() {
        return jdbc.sql("SELECT max(day) FROM daily_assignment")
                .query((rs, n) -> rs.getObject(1, LocalDate.class)).list().stream()
                .filter(Objects::nonNull).map(YearMonth::from).findFirst()
                .orElse(YearMonth.now());
    }

    @Transactional(readOnly = true)
    public List<Row> rows(long divisionId, YearMonth month) {
        LocalDate first = month.atDay(1);
        LocalDate last = month.atEndOfMonth();
        List<PersonRecord> people = jdbc.sql("""
                        SELECT p.id, p.rank, p.full_name, p.home_division_id AS first_division_id, p.departed_on
                        FROM person p
                        WHERE (p.departed_on IS NULL OR p.departed_on > :first)
                          AND (p.home_division_id = :division
                               OR EXISTS (SELECT 1 FROM transfer t WHERE t.person_id = p.id AND t.division_id = :division
                                  AND t.from_day <= :last)
                               OR EXISTS (SELECT 1 FROM attachment a WHERE a.person_id = p.id AND a.division_id = :division
                                  AND a.starts_on <= :last AND (a.ends_on IS NULL OR a.ends_on >= :first)))
                        ORDER BY p.id""")
                .param("division", divisionId).param("first", first).param("last", last)
                .query(PersonRecord.class).list();

        Map<Long, String> names = new HashMap<>();
        divisions().forEach(d -> names.put(d.id(), d.name()));
        Map<Long, NavigableMap<LocalDate, Long>> moves = new HashMap<>();
        jdbc.sql("SELECT person_id, from_day, division_id FROM transfer")
                .query(Move.class).list()
                .forEach(m -> moves.computeIfAbsent(m.personId(), k -> new TreeMap<>()).put(m.fromDay(), m.divisionId()));

        Map<Long, List<Period>> periods = new HashMap<>();
        jdbc.sql("""
                        SELECT a.person_id, a.division_id, d.name AS division_name, a.starts_on, a.ends_on
                        FROM attachment a JOIN division d ON d.id = a.division_id
                        WHERE a.starts_on <= :last AND (a.ends_on IS NULL OR a.ends_on >= :first)""")
                .param("first", first).param("last", last)
                .query(Period.class).list()
                .forEach(p -> periods.computeIfAbsent(p.personId(), k -> new ArrayList<>()).add(p));

        Map<Long, Map<LocalDate, String>> values = new HashMap<>();
        jdbc.sql("SELECT person_id, day, position_code AS code FROM daily_assignment WHERE day BETWEEN ? AND ?")
                .params(first, last)
                .query(Value.class).list()
                .forEach(v -> values.computeIfAbsent(v.personId(), k -> new HashMap<>()).put(v.day(), v.code()));

        List<Row> rows = new ArrayList<>();
        for (PersonRecord person : people) {
            NavigableMap<LocalDate, Long> history = moves.getOrDefault(person.id(), new TreeMap<>());
            List<Cell> cells = new ArrayList<>();
            boolean homeHere = false;
            boolean attachedHere = false;
            for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
                LocalDate date = day;
                var move = history.floorEntry(date);
                long home = move != null ? move.getValue() : person.firstDivisionId();
                Period period = periods.getOrDefault(person.id(), List.of()).stream()
                        .filter(p -> p.covers(date)).findFirst().orElse(null);
                String note = null;
                if (period != null) {
                    note = period.divisionId() == divisionId
                            ? "приданий з " + names.get(home)
                            : "приданий до " + period.divisionName();
                } else if (home != divisionId) {
                    note = "у підрозділі " + names.get(home);
                }
                boolean attached = period != null && period.divisionId() == divisionId;
                homeHere |= home == divisionId;
                attachedHere |= attached;
                boolean employed = person.departedOn() == null || date.isBefore(person.departedOn());
                cells.add(new Cell(date, values.getOrDefault(person.id(), Map.of()).getOrDefault(date, ""),
                        (home == divisionId || attached) && employed, note, period != null));
            }
            if (homeHere || attachedHere) {
                rows.add(new Row(person.id(), person.rank(), person.fullName(), !homeHere, cells));
            }
        }
        // свої спершу, придані після них
        rows.sort(Comparator.comparing(Row::attachedHere));
        return rows;
    }

    /**
     * Зберігає одну клітинку, лише якщо в базі досі те значення, яке бачив оператор.
     * Порожнє значення видаляє запис.
     */
    @Transactional
    public Result save(String user, long personId, LocalDate day, String expected, String value) {
        String before = expected.strip();
        String after = value.strip();
        boolean employed = jdbc.sql(
                        "SELECT count(*) FROM person WHERE id = ? AND (departed_on IS NULL OR departed_on > ?)")
                .params(personId, day).query(Integer.class).single() == 1;
        if (!employed) {
            return new Result(Status.UNAVAILABLE, current(personId, day));
        }
        if (!after.isEmpty() && jdbc.sql("SELECT count(*) FROM position WHERE code = ?")
                .param(after).query(Integer.class).single() == 0) {
            return new Result(Status.UNKNOWN_CODE, current(personId, day));
        }
        if (before.equals(after)) {
            String current = current(personId, day);
            return new Result(current.equals(after) ? Status.SAVED : Status.CONFLICT, current);
        }

        int changed;
        if (before.isEmpty()) {
            changed = jdbc.sql("""
                            INSERT INTO daily_assignment (person_id, day, position_code, rank_snapshot)
                            SELECT id, ?, ?, rank FROM person WHERE id = ?
                            ON CONFLICT (person_id, day) DO NOTHING""")
                    .params(day, after, personId).update();
        } else if (after.isEmpty()) {
            changed = jdbc.sql("DELETE FROM daily_assignment WHERE person_id = ? AND day = ? AND position_code = ?")
                    .params(personId, day, before).update();
        } else {
            changed = jdbc.sql("""
                            UPDATE daily_assignment SET position_code = ?, version = version + 1
                            WHERE person_id = ? AND day = ? AND position_code = ?""")
                    .params(after, personId, day, before).update();
        }
        if (changed == 0) {
            return new Result(Status.CONFLICT, current(personId, day));
        }
        audit.write(user, "cell", personId, day, before, after);
        return new Result(Status.SAVED, after);
    }

    /** Заповнює порожні клітинки дня значеннями попереднього. Заповнені не чіпає. */
    @Transactional
    public int copyPreviousDay(String user, long divisionId, LocalDate day) {
        List<Value> added = jdbc.sql("""
                        INSERT INTO daily_assignment (person_id, day, position_code, rank_snapshot)
                        SELECT p.id, :day, a.position_code, p.rank
                        FROM daily_assignment a JOIN person p ON p.id = a.person_id
                        LEFT JOIN attachment att ON att.person_id = p.id
                             AND att.starts_on <= :day AND (att.ends_on IS NULL OR att.ends_on >= :day)
                        WHERE a.day = :previous
                          AND (p.departed_on IS NULL OR p.departed_on > :day)
                          AND (home_division(p.id, :day) = :division OR att.division_id = :division)
                        ON CONFLICT (person_id, day) DO NOTHING
                        RETURNING person_id, day, position_code AS code""")
                .param("day", day).param("previous", day.minusDays(1)).param("division", divisionId)
                .query(Value.class).list();
        added.forEach(v -> audit.write(user, "cell.copy", v.personId(), v.day(), "", v.code()));
        return added.size();
    }

    private String current(long personId, LocalDate day) {
        return jdbc.sql("SELECT position_code FROM daily_assignment WHERE person_id = ? AND day = ?")
                .params(personId, day).query(String.class).optional().orElse("");
    }
}
