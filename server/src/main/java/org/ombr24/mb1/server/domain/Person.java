package org.ombr24.mb1.server.domain;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
public class Person {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String fullName;
    private String rank;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "home_division_id")
    private Division homeDivision;
    private LocalDate departedOn;
    @Version
    private long version;

    protected Person() {
    }

    public Person(String fullName, String rank, Division homeDivision) {
        this.fullName = fullName;
        this.rank = rank;
        this.homeDivision = homeDivision;
    }
}
