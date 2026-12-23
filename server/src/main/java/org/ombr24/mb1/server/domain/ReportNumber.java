package org.ombr24.mb1.server.domain;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
public class ReportNumber {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "division_id")
    private Division division;
    private LocalDate reportDate;
    private String number;

    protected ReportNumber() {
    }

    public ReportNumber(Division division, LocalDate reportDate, String number) {
        this.division = division;
        this.reportDate = reportDate;
        this.number = number;
    }
}
