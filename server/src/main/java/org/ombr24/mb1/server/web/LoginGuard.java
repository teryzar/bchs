package org.ombr24.mb1.server.web;

import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Тимчасово блокує вхід після серії невдач: для пари «логін + адреса» та для адреси загалом.
 * Блокування прив'язане до адреси, щоб чужий комп'ютер не міг закрити вхід операторові.
 * Лічильники живуть у пам'яті й скидаються після перезапуску.
 */
@Component
public class LoginGuard {

    static final int PER_LOGIN = 5;
    static final int PER_ADDRESS = 20;
    static final Duration WINDOW = Duration.ofMinutes(15);

    private record Failures(int count, Instant last) {
    }

    private final Map<String, Failures> failures = new ConcurrentHashMap<>();
    private final AuditLog audit;
    private Clock clock = Clock.systemUTC();

    public LoginGuard(AuditLog audit) {
        this.audit = audit;
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    public boolean blocked(String login, String address) {
        return reached(key(login, address), PER_LOGIN) || reached(address, PER_ADDRESS);
    }

    @EventListener
    void failed(AbstractAuthenticationFailureEvent event) {
        String login = event.getAuthentication().getName();
        String address = address(event.getAuthentication().getDetails());
        Instant now = clock.instant();
        failures.values().removeIf(f -> expired(f, now));
        if (count(key(login, address), now) == PER_LOGIN) {
            audit.write(login.length() > 100 ? login.substring(0, 100) : login,
                    "login.blocked", null, null, null, address);
        }
        count(address, now);
    }

    @EventListener
    void succeeded(AuthenticationSuccessEvent event) {
        failures.remove(key(event.getAuthentication().getName(), address(event.getAuthentication().getDetails())));
    }

    private int count(String key, Instant now) {
        return failures.merge(key, new Failures(1, now), (old, one) -> new Failures(old.count() + 1, now)).count();
    }

    private boolean reached(String key, int limit) {
        Failures found = failures.get(key);
        return found != null && found.count() >= limit && !expired(found, clock.instant());
    }

    private static boolean expired(Failures failures, Instant now) {
        return failures.last().plus(WINDOW).isBefore(now);
    }

    private static String key(String login, String address) {
        return address + " " + login;
    }

    private static String address(Object details) {
        return details instanceof WebAuthenticationDetails web ? web.getRemoteAddress() : "";
    }
}
