package org.ombr24.mb1.server.web;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class LoginGuardTest {

    private final LoginGuard guard = new LoginGuard(mock(AuditLog.class));

    private void fail(String login, String address) {
        var attempt = new UsernamePasswordAuthenticationToken(login, "x");
        attempt.setDetails(new WebAuthenticationDetails(address, null));
        guard.failed(new AuthenticationFailureBadCredentialsEvent(attempt, new BadCredentialsException("x")));
    }

    @Test
    void blocksLoginFromOneAddressOnlyAndExpires() {
        Instant start = Instant.parse("2026-12-01T00:00:00Z");
        guard.setClock(Clock.fixed(start, ZoneOffset.UTC));
        for (int i = 0; i < LoginGuard.PER_LOGIN; i++) {
            assertThat(guard.blocked("operator", "10.0.0.1")).isFalse();
            fail("operator", "10.0.0.1");
        }
        assertThat(guard.blocked("operator", "10.0.0.1")).isTrue();
        assertThat(guard.blocked("operator", "10.0.0.2")).isFalse();
        assertThat(guard.blocked("other", "10.0.0.1")).isFalse();

        guard.setClock(Clock.fixed(start.plus(LoginGuard.WINDOW).plusSeconds(1), ZoneOffset.UTC));
        assertThat(guard.blocked("operator", "10.0.0.1")).isFalse();
    }

    @Test
    void blocksAddressThatTriesManyLogins() {
        for (int i = 0; i < LoginGuard.PER_ADDRESS; i++) {
            fail("user" + i, "10.0.0.3");
        }
        assertThat(guard.blocked("anyone", "10.0.0.3")).isTrue();
    }
}
