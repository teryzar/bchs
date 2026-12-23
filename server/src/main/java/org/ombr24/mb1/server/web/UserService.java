package org.ombr24.mb1.server.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Service
public class UserService implements UserDetailsService, ApplicationRunner {

    static final int MIN_PASSWORD = 12;
    private static final Logger logger = LoggerFactory.getLogger(UserService.class);

    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final PasswordEncoder encoder = new BCryptPasswordEncoder();
    private final String firstLogin;
    private final String firstPassword;

    public UserService(JdbcClient jdbc, AuditLog audit,
                       @Value("${BCHS_ADMIN_LOGIN:}") String firstLogin,
                       @Value("${BCHS_ADMIN_PASSWORD:}") String firstPassword) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.firstLogin = firstLogin;
        this.firstPassword = firstPassword;
    }

    public record Account(long id, String login, String passwordHash, boolean operator, boolean admin,
                          boolean enabled) {
    }

    PasswordEncoder encoder() {
        return encoder;
    }

    /** Перший адміністратор, коли користувачів ще немає. */
    @Override
    public void run(ApplicationArguments args) {
        if (firstLogin.isBlank() || firstPassword.isBlank() || !list().isEmpty()) {
            return;
        }
        create("system", firstLogin, firstPassword, false, true);
        logger.info("Створено першого адміністратора");
    }

    @Override
    public UserDetails loadUserByUsername(String login) {
        Account account = find(login);
        if (account == null) {
            throw new UsernameNotFoundException("Невідомий користувач");
        }
        List<String> roles = new ArrayList<>();
        if (account.operator()) {
            roles.add("ROLE_OPERATOR");
        }
        if (account.admin()) {
            roles.add("ROLE_ADMIN");
        }
        return new User(account.login(), account.passwordHash(), account.enabled(), true, true, true,
                AuthorityUtils.createAuthorityList(roles.toArray(String[]::new)));
    }

    Account find(String login) {
        return jdbc.sql("SELECT * FROM app_user WHERE login = ?")
                .param(login).query(Account.class).optional().orElse(null);
    }

    public List<Account> list() {
        return jdbc.sql("SELECT * FROM app_user ORDER BY login").query(Account.class).list();
    }

    @Transactional
    public void create(String actor, String login, String password, boolean operator, boolean admin) {
        String name = login.strip();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Вкажіть логін");
        }
        if (find(name) != null) {
            throw new IllegalArgumentException("Такий логін уже є");
        }
        jdbc.sql("INSERT INTO app_user (login, password_hash, operator, admin) VALUES (?, ?, ?, ?)")
                .params(name, hash(password), operator, admin)
                .update();
        audit.write(actor, "user.create", null, null, null, describe(name, operator, admin, true));
    }

    /** Порожній пароль означає «не міняти». */
    @Transactional
    public void update(String actor, long id, String password, boolean operator, boolean admin, boolean enabled) {
        Account old = jdbc.sql("SELECT * FROM app_user WHERE id = ?").param(id).query(Account.class).single();
        if (old.login().equals(actor) && (!admin || !enabled)) {
            throw new IllegalArgumentException("Не можна забрати права адміністратора чи вимкнути самого себе");
        }
        String newHash = password == null || password.isEmpty() ? old.passwordHash() : hash(password);
        jdbc.sql("UPDATE app_user SET password_hash = ?, operator = ?, admin = ?, enabled = ? WHERE id = ?")
                .params(newHash, operator, admin, enabled, id)
                .update();
        String after = describe(old.login(), operator, admin, enabled)
                + (newHash.equals(old.passwordHash()) ? "" : ", новий пароль");
        audit.write(actor, "user.update", null, null,
                describe(old.login(), old.operator(), old.admin(), old.enabled()), after);
    }

    private String hash(String password) {
        // bcrypt приймає не більше 72 байтів (кирилиця займає по два)
        if (password.length() < MIN_PASSWORD || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException(
                    "Пароль має бути від " + MIN_PASSWORD + " символів і не довшим за 72 байти");
        }
        return encoder.encode(password);
    }

    private static String describe(String login, boolean operator, boolean admin, boolean enabled) {
        return login + ": оператор=" + operator + ", адмін=" + admin + ", увімкнений=" + enabled;
    }
}
