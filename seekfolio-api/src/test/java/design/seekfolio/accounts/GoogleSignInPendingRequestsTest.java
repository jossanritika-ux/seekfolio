package design.seekfolio.accounts;

import java.time.Duration;
import java.time.Instant;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** The sign-ins in flight: bound to the browser by a cookie, used once, expiring, and bounded in number. */
class GoogleSignInPendingRequestsTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T10:00:00Z"));
    private final GoogleSignInHandler.PendingRequests pending = new GoogleSignInHandler.PendingRequests(clock, false);

    private static OAuth2AuthorizationRequest request(String state) {
        return OAuth2AuthorizationRequest.authorizationCode().authorizationUri("https://google.example/authorize")
                .clientId("id").state(state).build();
    }

    private static MockHttpServletRequest callback(String state, String cookieState) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/auth/google/callback");
        request.setParameter("state", state);
        if (cookieState != null) {
            request.setCookies(new Cookie(GoogleSignInHandler.PendingRequests.cookieName(false), cookieState));
        }
        return request;
    }

    @Test
    void aRequestIsFoundWithItsStateAndCookieAndUsedOnce() {
        pending.saveAuthorizationRequest(request("s1"), new MockHttpServletRequest(), new MockHttpServletResponse());

        assertThat(pending.loadAuthorizationRequest(callback("s1", "s1"))).isNotNull();
        assertThat(pending.removeAuthorizationRequest(callback("s1", "s1"), new MockHttpServletResponse())).isNotNull();
        assertThat(pending.loadAuthorizationRequest(callback("s1", "s1"))).isNull();
    }

    @Test
    void aMissingOrDifferentCookieFindsNothingAndSpendsNothing() {
        pending.saveAuthorizationRequest(request("s1"), new MockHttpServletRequest(), new MockHttpServletResponse());

        assertThat(pending.loadAuthorizationRequest(callback("s1", null))).isNull();
        assertThat(pending.loadAuthorizationRequest(callback("s1", "s2"))).isNull();
        assertThat(pending.removeAuthorizationRequest(callback("s1", null), new MockHttpServletResponse())).isNull();
        assertThat(pending.loadAuthorizationRequest(callback("s1", "s1"))).as("the owner can still finish").isNotNull();
    }

    @Test
    void aRequestExpires() {
        pending.saveAuthorizationRequest(request("s1"), new MockHttpServletRequest(), new MockHttpServletResponse());

        clock.advance(GoogleSignInHandler.PENDING_LIFETIME.plus(Duration.ofSeconds(1)));

        assertThat(pending.loadAuthorizationRequest(callback("s1", "s1"))).isNull();
    }

    @Test
    void theNumberInFlightIsBounded() {
        for (int i = 0; i < GoogleSignInHandler.MAX_PENDING + 5; i++) {
            pending.saveAuthorizationRequest(request("s" + i), new MockHttpServletRequest(), new MockHttpServletResponse());
        }

        assertThat(pending.size()).isLessThanOrEqualTo(GoogleSignInHandler.MAX_PENDING);
    }

    @Test
    void theCookieIsPinnedToTheHostWhereverItIsSecure() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new GoogleSignInHandler.PendingRequests(clock, true).saveAuthorizationRequest(request("s1"), new MockHttpServletRequest(), response);

        String header = response.getHeader("Set-Cookie");
        assertThat(header).startsWith("__Host-google-state=s1;").contains("Secure", "HttpOnly", "SameSite=Lax", "Path=/");
        assertThat(header).doesNotContain("Domain");
    }
}
