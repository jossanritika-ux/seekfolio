package design.seekfolio.accounts;

import java.time.Duration;
import java.time.Instant;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class SessionCookiesTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
    private static final SessionService.SessionCookie SESSION =
            new SessionService.SessionCookie("v".repeat(43), NOW.plus(Duration.ofDays(30)));

    @Test
    void theSecureCookieIsHostPrefixedHttpOnlyLaxOnRootWithNoDomain() {
        String header = SessionCookies.set(SESSION, NOW, true);

        assertThat(header).startsWith("__Host-session=" + "v".repeat(43) + ";");
        assertThat(header).contains("Secure", "Path=/", "HttpOnly", "SameSite=Lax", "Max-Age=2592000");
        assertThat(header).doesNotContain("Domain");
    }

    @Test
    void thePlainHttpCookieHasNoHostPrefixBecauseABrowserWouldDropIt() {
        String header = SessionCookies.set(SESSION, NOW, false);

        assertThat(header).startsWith("seekfolio_session=" + "v".repeat(43) + ";");
        assertThat(header).doesNotContain("__Host-", "Secure", "Domain");
        assertThat(header).contains("Path=/", "HttpOnly", "SameSite=Lax", "Max-Age=2592000");
    }

    @Test
    void theNameFollowsTheSecureSetting() {
        assertThat(SessionCookies.nameFor(true)).isEqualTo("__Host-session");
        assertThat(SessionCookies.nameFor(false)).isEqualTo("seekfolio_session");
    }

    @Test
    void secureIsSetOnlyWhenConfigured() {
        assertThat(SessionCookies.set(SESSION, NOW, false)).doesNotContain("Secure");
        assertThat(SessionCookies.set(SESSION, NOW, true)).contains("Secure");
        assertThat(SessionCookies.clear(false)).doesNotContain("Secure");
        assertThat(SessionCookies.clear(true)).contains("Secure");
    }

    @Test
    void clearingEmptiesTheValueAndExpiresItNowUnderTheSameName() {
        String secure = SessionCookies.clear(true);
        String plain = SessionCookies.clear(false);

        assertThat(secure).startsWith("__Host-session=;");
        assertThat(secure).contains("Max-Age=0", "Path=/", "HttpOnly", "SameSite=Lax").doesNotContain("Domain");
        assertThat(plain).startsWith("seekfolio_session=;");
        assertThat(plain).contains("Max-Age=0", "Path=/");
    }

    @Test
    void theReaderTakesOnlyTheNameTheSettingAsksFor() {
        MockHttpServletRequest both = new MockHttpServletRequest();
        both.setCookies(new Cookie("seekfolio_session", "plain"), new Cookie("__Host-session", "host"));
        MockHttpServletRequest onlyPlain = new MockHttpServletRequest();
        onlyPlain.setCookies(new Cookie("seekfolio_session", "plain"));
        MockHttpServletRequest onlyHost = new MockHttpServletRequest();
        onlyHost.setCookies(new Cookie("__Host-session", "host"));

        assertThat(SessionCookies.valueOf(both, true)).isEqualTo("host");
        assertThat(SessionCookies.valueOf(both, false)).isEqualTo("plain");
        assertThat(SessionCookies.valueOf(onlyPlain, true)).as("a plain-named cookie is no session where __Host- is required").isNull();
        assertThat(SessionCookies.valueOf(onlyHost, false)).isNull();
        assertThat(SessionCookies.valueOf(new MockHttpServletRequest(), true)).isNull();
    }
}
