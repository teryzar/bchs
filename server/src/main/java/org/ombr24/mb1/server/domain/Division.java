package org.ombr24.mb1.server.domain;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
public class Division {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String name;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "commander_person_id")
    private Person commander;
    private String commanderTitle;
    private String reporterTitle;

    protected Division() {
    }

    public Division(String name, String commanderTitle, String reporterTitle) {
        this.name = name;
        this.commanderTitle = commanderTitle;
        this.reporterTitle = reporterTitle;
    }

    public void setCommander(Person commander) {
        this.commander = commander;
    }
}
