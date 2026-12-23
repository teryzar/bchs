package org.ombr24.mb1.server.importer;

import org.ombr24.mb1.server.domain.*;
import org.ombr24.mb1.server.importer.ImportData.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** Одноразове перенесення даних у порожню базу. Або записується все, або нічого. */
@Service
public class ImportService {

    /** Те саме, що TZPositions у консольній програмі. */
    private static final Set<String> TZ_CODES = Set.of("Спектра", "Самсунг");

    private final DivisionRepository divisions;
    private final PersonRepository persons;
    private final PositionRepository positions;
    private final DailyAssignmentRepository assignments;
    private final AttachmentRepository attachments;
    private final ReportNumberRepository reportNumbers;
    private final CommanderAppointmentRepository commanders;

    public ImportService(DivisionRepository divisions, PersonRepository persons, PositionRepository positions,
                         DailyAssignmentRepository assignments, AttachmentRepository attachments,
                         ReportNumberRepository reportNumbers, CommanderAppointmentRepository commanders) {
        this.divisions = divisions;
        this.persons = persons;
        this.positions = positions;
        this.assignments = assignments;
        this.attachments = attachments;
        this.reportNumbers = reportNumbers;
        this.commanders = commanders;
    }

    @Transactional
    public void save(ImportData data, Set<String> positions70,
                     Map<String, String> commanderTitles, Map<String, String> reporterTitles) {
        if (divisions.count() > 0) {
            throw new IllegalStateException("База вже містить дані. Імпорт виконується лише в порожню базу.");
        }

        Map<String, Division> divisionByName = new HashMap<>();
        for (String name : data.divisions()) {
            divisionByName.put(name, divisions.save(
                    new Division(name, commanderTitles.get(name), reporterTitles.get(name))));
        }

        Set<String> codes = new TreeSet<>(positions70);
        data.persons().forEach(p -> codes.addAll(p.positions().values()));
        codes.forEach(code -> positions.save(new Position(code, positions70.contains(code), TZ_CODES.contains(code))));
        positions.flush();

        Map<PersonKey, Person> personByKey = new HashMap<>();
        for (PersonRow row : data.persons()) {
            Division division = divisionByName.get(row.key().division());
            Person person = persons.save(new Person(row.key().name(), row.rank(), division));
            personByKey.put(row.key(), person);
            if (row.commander()) {
                commanders.save(new CommanderAppointment(division, person, null, null));
            }
            row.positions().forEach((day, code) ->
                    assignments.save(new DailyAssignment(person, day, code, row.rank())));
        }

        for (AttachmentRow row : data.attachments()) {
            attachments.save(new Attachment(personByKey.get(row.person()),
                    divisionByName.get(row.toDivision()), row.startsOn(), row.endsOn()));
        }
        for (ReportNumberRow row : data.reportNumbers()) {
            reportNumbers.save(new ReportNumber(divisionByName.get(row.division()), row.date(), row.number()));
        }
    }
}
