package org.ombr24.mb1.server.web;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

@Component
public class AuditLog {

    private final JdbcClient jdbc;

    public AuditLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void write(String user, String action, Long personId, LocalDate day, String oldValue, String newValue) {
        jdbc.sql("""
                        INSERT INTO audit_log (user_login, action, person_id, day, old_value, new_value)
                        VALUES (?, ?, ?, ?, ?, ?)""")
                .params(user, action, personId, day, oldValue, newValue)
                .update();
    }
}
