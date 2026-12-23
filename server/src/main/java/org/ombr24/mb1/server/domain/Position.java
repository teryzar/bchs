package org.ombr24.mb1.server.domain;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
public class Position {
    @Id
    private String code;
    @Column(name = "in_70")
    private boolean in70;
    @Column(name = "is_tz")
    private boolean tz;

    protected Position() {
    }

    public Position(String code, boolean in70, boolean tz) {
        this.code = code;
        this.in70 = in70;
        this.tz = tz;
    }
}
