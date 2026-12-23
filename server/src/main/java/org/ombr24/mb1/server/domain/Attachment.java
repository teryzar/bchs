package org.ombr24.mb1.server.domain;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
public class Attachment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "person_id")
    private Person person;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "division_id")
    private Division division;
    private LocalDate startsOn;
    private LocalDate endsOn;

    protected Attachment() {
    }

    public Attachment(Person person, Division division, LocalDate startsOn, LocalDate endsOn) {
        this.person = person;
        this.division = division;
        this.startsOn = startsOn;
        this.endsOn = endsOn;
    }
}
