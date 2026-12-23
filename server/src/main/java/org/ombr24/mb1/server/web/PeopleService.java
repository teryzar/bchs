package org.ombr24.mb1.server.web;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * Особовий склад і придання. IllegalArgumentException містить повідомлення для оператора.
 */
@Service
public class PeopleService {

    private final JdbcClient jdbc;
    private final AuditLog audit;

    public PeopleService(JdbcClient jdbc, AuditLog audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public record Person(long id, String fullName, String rank, long homeDivisionId, LocalDate departedOn,
                         boolean commander) {
    }

    public record Attachment(long id, long personId, String fullName, String fromDivision, String toDivision,
                             LocalDate startsOn, LocalDate endsOn) {
    }

    /** fromDivision — звідки переведення; last позначає останнє переведення людини, лише його можна скасувати. */
    public record Transfer(long id, long personId, String fullName, String fromDivision, String toDivision,
                           LocalDate fromDay, boolean last) {
    }

    /**
     * Призначення командира: startsOn = null — початок невідомий; endsOn — останній день з урахуванням
     * наступного призначення; last — найновіше в підрозділі.
     */
    public record Commander(long id, long personId, String fullName, LocalDate startsOn, LocalDate endsOn,
                            boolean last) {
    }

    /** Призначення командирів підрозділу, новіші зверху. */
    public List<Commander> commanders(long divisionId) {
        return jdbc.sql("""
                        SELECT c.id, c.person_id, p.full_name, c.starts_on,
                               least(c.ends_on, lead(c.starts_on) OVER (ORDER BY c.starts_on NULLS FIRST) - 1) AS ends_on,
                               row_number() OVER (ORDER BY c.starts_on DESC NULLS LAST) = 1 AS last
                        FROM commander_appointment c JOIN person p ON p.id = c.person_id
                        WHERE c.division_id = ?
                        ORDER BY c.starts_on DESC NULLS LAST""")
                .param(divisionId).query(Commander.class).list();
    }

    public List<Transfer> transfers(long divisionId) {
        return jdbc.sql("""
                        SELECT * FROM (
                            SELECT t.id, p.id AS person_id, p.full_name, source.name AS from_division,
                                   target.name AS to_division, t.from_day,
                                   t.from_day = (SELECT max(from_day) FROM transfer WHERE person_id = p.id) AS last,
                                   source.id AS source_id, target.id AS target_id
                            FROM transfer t
                            JOIN person p ON p.id = t.person_id
                            JOIN division source ON source.id = home_division(p.id, t.from_day - 1)
                            JOIN division target ON target.id = t.division_id) x
                        WHERE source_id = :division OR target_id = :division
                        ORDER BY from_day DESC""")
                .param("division", divisionId)
                .query((rs, n) -> new Transfer(rs.getLong("id"), rs.getLong("person_id"), rs.getString("full_name"),
                        rs.getString("from_division"), rs.getString("to_division"),
                        rs.getObject("from_day", LocalDate.class), rs.getBoolean("last")))
                .list();
    }

    /**
     * З дати from людина в іншому підрозділі; раніші дні лишаються за попереднім.
     * Придання від цієї дати закриваються: переведення їх замінює.
     */
    @Transactional
    public void transfer(String user, long personId, long divisionId, LocalDate from) {
        lockPerson(personId);
        Person person = person(personId);
        if (person.departedOn() != null) {
            throw new IllegalArgumentException("Людина вибула");
        }
        int later = jdbc.sql("SELECT count(*) FROM transfer WHERE person_id = ? AND from_day >= ?")
                .params(personId, from).query(Integer.class).single();
        if (later > 0) {
            throw new IllegalArgumentException("Є переведення з цієї або пізнішої дати: спершу скасуйте його");
        }
        if (person.homeDivisionId() == divisionId) {
            throw new IllegalArgumentException("Людина вже в цьому підрозділі");
        }
        requireUniqueName(divisionId, person.fullName(), personId);
        jdbc.sql("INSERT INTO transfer (person_id, from_day, division_id) VALUES (?, ?, ?)")
                .params(personId, from, divisionId).update();
        jdbc.sql("DELETE FROM attachment WHERE person_id = ? AND starts_on >= ?").params(personId, from).update();
        jdbc.sql("UPDATE attachment SET ends_on = ? WHERE person_id = ? AND (ends_on IS NULL OR ends_on >= ?)")
                .params(from.minusDays(1), personId, from).update();
        endCommand(user, personId, from);
        audit.write(user, "person.transfer", personId, from,
                String.valueOf(person.homeDivisionId()), String.valueOf(divisionId));
    }

    /** Скасовує помилкове переведення. Закриті ним придання та командування самі не відновлюються. */
    @Transactional
    public void cancelTransfer(String user, long transferId) {
        record Found(long personId, LocalDate fromDay, long divisionId) {
        }
        Found found = jdbc.sql("SELECT person_id, from_day, division_id FROM transfer WHERE id = ?")
                .param(transferId).query(Found.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("Переведення вже скасоване"));
        lockPerson(found.personId());
        int later = jdbc.sql("SELECT count(*) FROM transfer WHERE person_id = ? AND from_day > ?")
                .params(found.personId(), found.fromDay()).query(Integer.class).single();
        if (later > 0) {
            throw new IllegalArgumentException("Спершу скасуйте пізніше переведення");
        }
        if (jdbc.sql("DELETE FROM transfer WHERE id = ?").param(transferId).update() == 0) {
            throw new IllegalArgumentException("Переведення вже скасоване");
        }
        Person person = person(found.personId());
        requireUniqueName(person.homeDivisionId(), person.fullName(), person.id());
        // призначення в підрозділі, куди переводили, більше не мають підстави
        endCommand(user, found.personId(), found.fromDay());
        audit.write(user, "person.transfer.cancel", found.personId(), found.fromDay(),
                String.valueOf(found.divisionId()), String.valueOf(person.homeDivisionId()));
    }

    public List<Person> people(long divisionId) {
        return jdbc.sql("""
                        SELECT p.id, p.full_name, p.rank, d.id AS home_division_id, p.departed_on,
                               p.id IS NOT DISTINCT FROM commander_on(d.id, ?) AS commander
                        FROM person p JOIN division d ON d.id = home_division(p.id, ?)
                        WHERE d.id = ? ORDER BY p.id""")
                .params(LocalDate.now(), LocalDate.now(), divisionId).query(Person.class).list();
    }

    /** Придання з цього підрозділу та до нього. */
    public List<Attachment> attachments(long divisionId) {
        return jdbc.sql("""
                        SELECT a.id, p.id AS person_id, p.full_name, home.name AS from_division,
                               target.name AS to_division, a.starts_on, a.ends_on
                        FROM attachment a
                        JOIN person p ON p.id = a.person_id
                        JOIN division home ON home.id = home_division(p.id, a.starts_on)
                        JOIN division target ON target.id = a.division_id
                        WHERE home.id = :division OR target.id = :division
                        ORDER BY a.ends_on DESC NULLS FIRST, a.starts_on DESC""")
                .param("division", divisionId).query(Attachment.class).list();
    }

    @Transactional
    public void add(String user, long divisionId, String fullName, String rank) {
        String name = clean(fullName, "Вкажіть ПІБ");
        String title = clean(rank, "Вкажіть звання");
        requireUniqueName(divisionId, name, 0);
        long id = jdbc.sql("INSERT INTO person (full_name, rank, home_division_id) VALUES (?, ?, ?) RETURNING id")
                .params(name, title, divisionId).query(Long.class).single();
        audit.write(user, "person.add", id, null, null, title + " " + name);
    }

    /** Нове звання діє з дати from: раніші дні зберігають старе. */
    @Transactional
    public void edit(String user, long personId, String fullName, String rank, LocalDate from) {
        Person old = person(personId);
        String name = clean(fullName, "Вкажіть ПІБ");
        String title = clean(rank, "Вкажіть звання");
        requireUniqueName(old.homeDivisionId(), name, personId);
        jdbc.sql("UPDATE person SET full_name = ?, rank = ?, version = version + 1 WHERE id = ?")
                .params(name, title, personId).update();
        if (!title.equals(old.rank())) {
            jdbc.sql("UPDATE daily_assignment SET rank_snapshot = ? WHERE person_id = ? AND day >= ?")
                    .params(title, personId, from).update();
        }
        audit.write(user, "person.edit", personId, from,
                old.rank() + " " + old.fullName(), title + " " + name);
    }

    /** З дати date людини немає: записи й придання від цієї дати прибираються. */
    @Transactional
    public void depart(String user, long personId, LocalDate date) {
        lockPerson(personId);
        Person old = person(personId);
        if (old.departedOn() != null) {
            throw new IllegalArgumentException("Вибуття вже позначене");
        }
        jdbc.sql("UPDATE person SET departed_on = ?, version = version + 1 WHERE id = ?")
                .params(date, personId).update();
        int removed = jdbc.sql("DELETE FROM daily_assignment WHERE person_id = ? AND day >= ?")
                .params(personId, date).update();
        jdbc.sql("DELETE FROM attachment WHERE person_id = ? AND starts_on >= ?").params(personId, date).update();
        jdbc.sql("UPDATE attachment SET ends_on = ? WHERE person_id = ? AND (ends_on IS NULL OR ends_on >= ?)")
                .params(date.minusDays(1), personId, date).update();
        endCommand(user, personId, date);
        audit.write(user, "person.depart", personId, date, null, "прибрано записів: " + removed);
    }

    @Transactional
    public void restore(String user, long personId) {
        Person old = person(personId);
        requireUniqueName(old.homeDivisionId(), old.fullName(), personId);
        jdbc.sql("UPDATE person SET departed_on = NULL, version = version + 1 WHERE id = ?")
                .param(personId).update();
        audit.write(user, "person.restore", personId, old.departedOn(), null, null);
    }

    /**
     * Людина — командир підрозділу з дати from. expected — id найновішого призначення, яке бачив оператор
     * (0, якщо призначень не було). Заплановані переведення чи вибуття завершують командування напередодні.
     */
    @Transactional
    public void makeCommander(String user, long divisionId, long personId, LocalDate from, long expected) {
        // порядок блокувань завжди один: людина, потім підрозділ
        lockPerson(personId);
        lockDivision(divisionId);
        Person person = person(personId);
        if (latestAppointment(divisionId) != expected) {
            throw new IllegalArgumentException("Командира змінив інший оператор: перевірте й повторіть");
        }
        int later = jdbc.sql("SELECT count(*) FROM commander_appointment WHERE division_id = ? AND starts_on >= ?")
                .params(divisionId, from).query(Integer.class).single();
        if (later > 0) {
            throw new IllegalArgumentException("Є призначення з цієї або пізнішої дати: спершу скасуйте його");
        }
        if (person.departedOn() != null && !person.departedOn().isAfter(from)) {
            throw new IllegalArgumentException("Людина вибула");
        }
        long homeThen = jdbc.sql("SELECT home_division(?, ?)").params(personId, from).query(Long.class).single();
        if (homeThen != divisionId) {
            throw new IllegalArgumentException(
                    "На цю дату людина в іншому підрозділі: командиром може бути лише людина цього підрозділу");
        }
        String previous = commanderOn(divisionId, from);
        if (previous.equals(String.valueOf(personId))) {
            throw new IllegalArgumentException("Людина вже командир на цю дату");
        }
        // least пропускає NULL: без переведень і вибуття ends_on лишається порожнім
        jdbc.sql("""
                        INSERT INTO commander_appointment (division_id, person_id, starts_on, ends_on)
                        SELECT :division, id, :from,
                               least((SELECT min(from_day) FROM transfer WHERE person_id = :person AND from_day > :from),
                                     departed_on) - 1
                        FROM person WHERE id = :person""")
                .param("division", divisionId).param("person", personId).param("from", from).update();
        audit.write(user, "division.commander", personId, from,
                "підрозділ " + divisionId + ", командир " + previous,
                "підрозділ " + divisionId + ", командир " + personId);
    }

    /** Видаляє помилкове призначення: лише найновіше в підрозділі та з відомим початком. */
    @Transactional
    public void cancelCommander(String user, long appointmentId) {
        record Found(long divisionId, long personId, LocalDate startsOn) {
        }
        String select = "SELECT division_id, person_id, starts_on FROM commander_appointment WHERE id = ?";
        long divisionId = jdbc.sql(select).param(appointmentId).query(Found.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("Призначення вже скасоване"))
                .divisionId();
        lockDivision(divisionId);
        // поки чекали блокування, призначення могли змінити
        Found found = jdbc.sql(select).param(appointmentId).query(Found.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("Призначення вже скасоване"));
        if (latestAppointment(divisionId) != appointmentId) {
            throw new IllegalArgumentException("Спершу скасуйте пізніше призначення");
        }
        if (found.startsOn() == null) {
            throw new IllegalArgumentException(
                    "Призначення без відомої дати скасувати не можна: призначте командира з потрібної дати");
        }
        jdbc.sql("DELETE FROM commander_appointment WHERE id = ?").param(appointmentId).update();
        audit.write(user, "division.commander.cancel", found.personId(), found.startsOn(),
                "підрозділ " + divisionId + ", командир " + found.personId(),
                "підрозділ " + divisionId + ", командир " + commanderOn(divisionId, found.startsOn()));
    }

    /**
     * З дати from людина більше ніде не командує: пізніші призначення видаляються, решта закінчуються напередодні.
     * Кінець ставиться й там, де вже є наступник: інакше скасування наступника повернуло б командування.
     */
    private void endCommand(String user, long personId, LocalDate from) {
        // рядок людини вже заблокований тим, хто викликає; підрозділи — завжди в порядку id
        jdbc.sql("""
                        SELECT id FROM division
                        WHERE id IN (SELECT division_id FROM commander_appointment WHERE person_id = ?)
                        ORDER BY id FOR NO KEY UPDATE""")
                .param(personId).query(Long.class).list();
        record Affected(long divisionId, LocalDate day) {
        }
        List<Affected> affected = jdbc.sql("""
                        SELECT division_id, greatest(starts_on, ?) AS day FROM commander_appointment
                        WHERE person_id = ? AND (ends_on IS NULL OR ends_on >= ?)
                        ORDER BY division_id, day""")
                .params(from, personId, from).query(Affected.class).list();
        List<String> before = affected.stream().map(a -> commanderOn(a.divisionId(), a.day())).toList();
        jdbc.sql("DELETE FROM commander_appointment WHERE person_id = ? AND starts_on >= ?")
                .params(personId, from).update();
        jdbc.sql("UPDATE commander_appointment SET ends_on = ? WHERE person_id = ? AND (ends_on IS NULL OR ends_on >= ?)")
                .params(from.minusDays(1), personId, from).update();
        for (int i = 0; i < affected.size(); i++) {
            Affected a = affected.get(i);
            String after = commanderOn(a.divisionId(), a.day());
            if (!after.equals(before.get(i))) {
                audit.write(user, "division.commander.end", personId, a.day(),
                        "підрозділ " + a.divisionId() + ", командир " + before.get(i),
                        "підрозділ " + a.divisionId() + ", командир " + after);
            }
        }
    }

    @Transactional
    public void attach(String user, long personId, long divisionId, LocalDate from, LocalDate to) {
        Person person = person(personId);
        long homeThen = jdbc.sql("SELECT home_division(?, ?)").params(personId, from).query(Long.class).single();
        int crossed = jdbc.sql("""
                        SELECT count(*) FROM transfer WHERE person_id = ? AND from_day > ?
                          AND from_day <= coalesce(?::date, 'infinity'::date)""")
                .params(personId, from, to).query(Integer.class).single();
        if (crossed > 0) {
            throw new IllegalArgumentException("Придання перетинає переведення: вкажіть кінець до дати переведення");
        }
        if (homeThen == divisionId) {
            throw new IllegalArgumentException("Не можна придати людину до її власного підрозділу");
        }
        if (to != null && to.isBefore(from)) {
            throw new IllegalArgumentException("Кінець придання раніше за початок");
        }
        if (person.departedOn() != null) {
            throw new IllegalArgumentException("Людина вибула");
        }
        try {
            jdbc.sql("INSERT INTO attachment (person_id, division_id, starts_on, ends_on) VALUES (?, ?, ?, ?)")
                    .params(personId, divisionId, from, to).update();
        } catch (DataIntegrityViolationException e) {
            throw new IllegalArgumentException("На ці дати людина вже придана: спершу закрийте те придання");
        }
        audit.write(user, "attachment.add", personId, from, null, "до " + divisionId + ", по " + to);
    }

    /** to — останній день придання. */
    @Transactional
    public void closeAttachment(String user, long attachmentId, LocalDate to) {
        Attachment old = attachment(attachmentId);
        if (to.isBefore(old.startsOn())) {
            throw new IllegalArgumentException("Кінець придання раніше за початок");
        }
        try {
            jdbc.sql("UPDATE attachment SET ends_on = ? WHERE id = ?").params(to, attachmentId).update();
        } catch (DataIntegrityViolationException e) {
            throw new IllegalArgumentException("Ці дати перетинаються з іншим приданням");
        }
        audit.write(user, "attachment.close", old.personId(), old.startsOn(),
                String.valueOf(old.endsOn()), to.toString());
    }

    @Transactional
    public void deleteAttachment(String user, long attachmentId) {
        Attachment old = attachment(attachmentId);
        jdbc.sql("DELETE FROM attachment WHERE id = ?").param(attachmentId).update();
        audit.write(user, "attachment.delete", old.personId(), old.startsOn(),
                old.toDivision() + ", по " + old.endsOn(), null);
    }

    private void lockPerson(long id) {
        jdbc.sql("SELECT id FROM person WHERE id = ? FOR NO KEY UPDATE").param(id).query(Long.class).list();
    }

    private void lockDivision(long id) {
        jdbc.sql("SELECT id FROM division WHERE id = ? FOR NO KEY UPDATE").param(id).query(Long.class).list();
    }

    /** id найновішого призначення підрозділу або 0. */
    private long latestAppointment(long divisionId) {
        return jdbc.sql("""
                        SELECT coalesce((SELECT id FROM commander_appointment WHERE division_id = ?
                                         ORDER BY starts_on DESC NULLS LAST LIMIT 1), 0)""")
                .param(divisionId).query(Long.class).single();
    }

    /** id командира на дату текстом для журналу або «немає». */
    private String commanderOn(long divisionId, LocalDate day) {
        return jdbc.sql("SELECT coalesce(commander_on(?, ?)::text, 'немає')")
                .params(divisionId, day).query(String.class).single();
    }

    private Person person(long id) {
        return jdbc.sql("""
                        SELECT id, full_name, rank, home_division(id, 'infinity') AS home_division_id,
                               departed_on, false AS commander
                        FROM person WHERE id = ?""")
                .param(id).query(Person.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("Людину не знайдено"));
    }

    private Attachment attachment(long id) {
        return jdbc.sql("""
                        SELECT a.id, a.person_id, p.full_name, '' AS from_division, d.name AS to_division,
                               a.starts_on, a.ends_on
                        FROM attachment a JOIN person p ON p.id = a.person_id
                        JOIN division d ON d.id = a.division_id WHERE a.id = ?""")
                .param(id).query(Attachment.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("Придання вже видалене"));
    }

    private void requireUniqueName(long divisionId, String name, long exceptId) {
        int same = jdbc.sql("""
                        SELECT count(*) FROM person
                        WHERE home_division(id, 'infinity') = ? AND full_name = ? AND departed_on IS NULL AND id <> ?""")
                .params(divisionId, name, exceptId).query(Integer.class).single();
        if (same > 0) {
            throw new IllegalArgumentException("У підрозділі вже є людина з таким ПІБ");
        }
    }

    private static String clean(String value, String message) {
        String result = value.strip().replaceAll("\\s+", " ");
        if (result.isEmpty()) {
            throw new IllegalArgumentException(message);
        }
        return result;
    }
}
