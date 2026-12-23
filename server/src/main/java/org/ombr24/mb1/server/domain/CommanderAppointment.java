package org.ombr24.mb1.server.domain;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
public class CommanderAppointment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "division_id")
    private Division division;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "person_id")
    private Person person;
    private LocalDate startsOn;
    private LocalDate endsOn;

    protected CommanderAppointment() {
    }

    public CommanderAppointment(Division division, Person person, LocalDate startsOn, LocalDate endsOn) {
        this.division = division;
        this.person = person;
        this.startsOn = startsOn;
        this.endsOn = endsOn;
    }
}
