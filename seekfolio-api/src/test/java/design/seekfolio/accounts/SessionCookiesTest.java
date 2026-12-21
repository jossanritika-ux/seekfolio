package design.seekfolio.accounts;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SessionCookiesTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
    private static final SessionService.SessionCookie SESSION =
            new SessionService.SessionCookie("v".repeat(43), NOW.plus(Duration.ofDays(30)));

    @Test
    void theCookieIsHostPrefixedHttpOnlyLaxOnRootWithNoDomain() {
        String header = SessionCookies.set(SESSION, NOW, false);

        assertThat(header).startsWith("__Host-session=" + "v".repeat(43) + ";");
        assertThat(header).contains("Path=/", "HttpOnly", "SameSite=Lax", "Max-Age=2592000");
        assertThat(header).doesNotContain("Domain");
    }

    @Test
    void secureIsSetOnlyWhenConfigured() {
        assertThat(SessionCookies.set(SESSION, NOW, false)).doesNotContain("Secure");
        assertThat(SessionCookies.set(SESSION, NOW, true)).contains("Secure");
        assertThat(SessionCookies.clear(false)).doesNotContain("Secure");
        assertThat(SessionCookies.clear(true)).contains("Secure");
    }

    @Test
    void clearingEmptiesTheValueAndExpiresItNow() {
        String header = SessionCookies.clear(true);

        assertThat(header).startsWith("__Host-session=;");
        assertThat(header).contains("Max-Age=0", "Path=/", "HttpOnly", "SameSite=Lax").doesNotContain("Domain");
    }
}
