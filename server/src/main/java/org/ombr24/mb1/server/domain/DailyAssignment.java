package org.ombr24.mb1.server.domain;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
public class DailyAssignment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "person_id")
    private Person person;
    private LocalDate day;
    private String positionCode;
    private String rankSnapshot;
    @Version
    private long version;

    protected DailyAssignment() {
    }

    public DailyAssignment(Person person, LocalDate day, String positionCode, String rankSnapshot) {
        this.person = person;
        this.day = day;
        this.positionCode = positionCode;
        this.rankSnapshot = rankSnapshot;
    }
}
