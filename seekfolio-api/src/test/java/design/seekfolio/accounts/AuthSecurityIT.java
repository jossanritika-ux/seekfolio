package design.seekfolio.accounts;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What an attacker, a stale link or a stolen cookie can and cannot do. */
class AuthSecurityIT extends AccountsIntegrationTest {

    private String csrfOf(String session) throws Exception {
        String body = mvc.perform(from(get("/api/me")).cookie(cookie(session))).andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(body, "$.csrf");
    }

    @Test
    void anUnknownAndAKnownAddressGetTheSameAnswer() throws Exception {
        signIn("known@example.com");
        mailer.clear();

        MvcResult known = askForLink("known@example.com");
        MvcResult unknown = askForLink("stranger@example.com");

        assertThat(unknown.getResponse().getStatus()).isEqualTo(known.getResponse().getStatus()).isEqualTo(202);
        assertThat(unknown.getResponse().getContentAsString()).isEqualTo(known.getResponse().getContentAsString());
        assertThat(unknown.getResponse().getContentType()).isEqualTo(known.getResponse().getContentType());
        assertThat(unknown.getResponse().getHeaderNames()).containsExactlyInAnyOrderElementsOf(known.getResponse().getHeaderNames());
        assertThat(mailer.sent()).as("both get a mail").hasSize(2);
    }

    @Test
    void anUnknownAndAKnownAddressTakeAboutTheSameTime() throws Exception {
        signIn("known@example.com");
        List<Long> known = new ArrayList<>();
        List<Long> unknown = new ArrayList<>();
        // The hourly limit is five per address: stay inside it for both, and warm up first.
        askForLink("warm@example.com");
        for (int i = 0; i < 3; i++) {
            known.add(timeOf("known@example.com"));
            unknown.add(timeOf("stranger" + i + "@example.com"));
        }
        Collections.sort(known);
        Collections.sort(unknown);

        long gapMillis = Math.abs(known.get(1) - unknown.get(1)) / 1_000_000;
        assertThat(gapMillis).as("median latency gap in ms, known %s unknown %s", known, unknown).isLessThan(250);
    }

    private long timeOf(String email) throws Exception {
        long start = System.nanoTime();
        askForLink(email);
        return System.nanoTime() - start;
    }

    @Test
    void theSixthRequestForOneAddressInAnHourLooksTheSameAndSendsNothing() throws Exception {
        for (int i = 0; i < 5; i++) {
            askForLink("ann@example.com");
        }
        assertThat(mailer.sent()).hasSize(5);

        MvcResult sixth = askForLink("ann@example.com");

        assertThat(sixth.getResponse().getStatus()).isEqualTo(202);
        assertThat(sixth.getResponse().getContentAsString()).isEqualTo("{\"status\":\"sent\"}");
        assertThat(mailer.sent()).hasSize(5);
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM login_tokens", Long.class)).isEqualTo(5);
    }

    @Test
    void theTwentyFirstLinkAskedForByOneClientInAnHourSendsNothing() throws Exception {
        for (int i = 0; i < 20; i++) {
            askForLink("user" + i + "@example.com");
        }
        assertThat(mailer.sent()).hasSize(20);
        clock.advance(Duration.ofMinutes(2));

        MvcResult next = askForLink("one-more@example.com");

        assertThat(next.getResponse().getStatus()).isEqualTo(202);
        assertThat(mailer.sent()).hasSize(20);
    }

    @Test
    void aFlurryOfRequestsFromOneClientIsAnswered429WithRetryAfter() throws Exception {
        MvcResult last = null;
        for (int i = 0; i < 25; i++) {
            last = mvc.perform(from(post("/api/auth/email")).contentType("application/json")
                    .content("{\"email\":\"not an address\"}")).andReturn();
        }

        assertThat(last.getResponse().getStatus()).isEqualTo(429);
        assertThat(Long.parseLong(last.getResponse().getHeader("Retry-After"))).isPositive();
        assertThat(last.getResponse().getContentAsString()).isEqualTo("{\"error\":\"rate_limited\"}");
    }

    @Test
    void aLinkWorksOnlyOnce() throws Exception {
        askForLink("ann@example.com");
        String token = lastToken();

        assertThat(sessionCookieOf(verify(token))).isNotNull();
        MvcResult second = verify(token);

        assertThat(second.getResponse().getHeader("Location")).isEqualTo("/?login=expired");
        assertThat(sessionCookieOf(second)).isNull();
    }

    @Test
    void twoSimultaneousUsesOfOneLinkSignInOnlyOnce() throws Exception {
        askForLink("ann@example.com");
        String token = lastToken();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            List<java.util.concurrent.Future<String>> attempts = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                attempts.add(pool.submit(() -> sessionCookieOf(verify(token))));
            }
            int signedIn = 0;
            for (var attempt : attempts) {
                if (attempt.get() != null) {
                    signedIn++;
                }
            }
            assertThat(signedIn).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anExpiredLinkFails() throws Exception {
        askForLink("ann@example.com");
        String token = lastToken();

        clock.advance(Duration.ofMinutes(16));

        MvcResult result = verify(token);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/?login=expired");
        assertThat(sessionCookieOf(result)).isNull();
    }

    @Test
    void aLinkFromAnotherRequestForTheSameAddressStillWorksIndependently() throws Exception {
        askForLink("ann@example.com");
        String first = lastToken();
        askForLink("ann@example.com");
        String second = lastToken();

        assertThat(sessionCookieOf(verify(second))).isNotNull();
        assertThat(sessionCookieOf(verify(first))).isNotNull();
    }

    @Test
    void aStateChangingRequestWithoutTheCsrfHeaderIs403() throws Exception {
        String session = signIn("ann@example.com");

        mvc.perform(from(post("/api/auth/logout")).cookie(cookie(session)))
                .andExpect(status().isForbidden())
                .andExpect(content().json("{\"error\":\"csrf\"}", true));
        mvc.perform(from(post("/api/auth/logout")).cookie(cookie(session)).header("X-SeekFolio-CSRF", "wrong"))
                .andExpect(status().isForbidden());
        mvc.perform(from(post("/api/auth/logout")).cookie(cookie(session)).header("X-SeekFolio-CSRF", session))
                .andExpect(status().isForbidden());
        mvc.perform(from(get("/api/me")).cookie(cookie(session))).andExpect(status().isOk());
    }

    @Test
    void theCsrfRuleCoversEveryUnsafeMethodUnderApi() throws Exception {
        String session = signIn("ann@example.com");

        mvc.perform(from(post("/api/jobs")).cookie(cookie(session))).andExpect(status().isForbidden());
        mvc.perform(from(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/me/state")).cookie(cookie(session)))
                .andExpect(status().isForbidden());
        mvc.perform(from(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/me")).cookie(cookie(session)))
                .andExpect(status().isForbidden());
    }

    @Test
    void theCsrfValueOfOneSessionDoesNotWorkForAnother() throws Exception {
        String mine = signIn("ann@example.com");
        String theirs = signIn("bob@example.com");

        mvc.perform(from(post("/api/auth/logout")).cookie(cookie(mine)).header("X-SeekFolio-CSRF", csrfOf(theirs)))
                .andExpect(status().isForbidden());
        mvc.perform(from(post("/api/auth/logout")).cookie(cookie(mine)).header("X-SeekFolio-CSRF", csrfOf(mine)))
                .andExpect(status().isNoContent());
    }

    @Test
    void aCookieForgedByChangingOneCharacterIs401() throws Exception {
        String session = signIn("ann@example.com");

        for (int i = 0; i < session.length(); i += 7) {
            char swapped = session.charAt(i) == 'A' ? 'B' : 'A';
            String forged = session.substring(0, i) + swapped + session.substring(i + 1);
            mvc.perform(from(get("/api/me")).cookie(cookie(forged)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().json("{\"error\":\"unauthenticated\"}", true));
        }
    }

    @Test
    void noCookieAndGarbageCookiesAre401OnTheProtectedApi() throws Exception {
        mvc.perform(from(get("/api/me"))).andExpect(status().isUnauthorized());
        mvc.perform(from(get("/api/me")).cookie(cookie("' OR 1=1 --"))).andExpect(status().isUnauthorized());
        mvc.perform(from(get("/api/me")).cookie(cookie("x".repeat(5000)))).andExpect(status().isUnauthorized());
        mvc.perform(from(get("/api/anything-else"))).andExpect(status().isUnauthorized());
    }

    @Test
    void revokeAllEndsEverySessionOfTheUser() throws Exception {
        String laptop = signIn("ann@example.com");
        String phone = signIn("ann@example.com");
        String other = signIn("bob@example.com");
        UserId ann = new UserId(jdbc.getJdbcTemplate().queryForObject(
                "SELECT id FROM users WHERE email = 'ann@example.com'", java.util.UUID.class));

        sessions.revokeAll(ann);

        mvc.perform(from(get("/api/me")).cookie(cookie(laptop))).andExpect(status().isUnauthorized());
        mvc.perform(from(get("/api/me")).cookie(cookie(phone))).andExpect(status().isUnauthorized());
        mvc.perform(from(get("/api/me")).cookie(cookie(other))).andExpect(status().isOk());
    }

    @Test
    void aSessionEndsWhenItsTimeIsUpAndSlidesWhileUsed() throws Exception {
        String session = signIn("ann@example.com");

        clock.advance(Duration.ofDays(20));
        mvc.perform(from(get("/api/me")).cookie(cookie(session))).andExpect(status().isOk());
        clock.advance(Duration.ofDays(20));
        mvc.perform(from(get("/api/me")).cookie(cookie(session))).andExpect(status().isOk());
        clock.advance(Duration.ofDays(31));
        mvc.perform(from(get("/api/me")).cookie(cookie(session))).andExpect(status().isUnauthorized());
    }

    @Test
    void aDeletedUsersSessionStopsWorking() throws Exception {
        String session = signIn("ann@example.com");

        jdbc.getJdbcTemplate().update("UPDATE users SET deleted_at = now()");

        mvc.perform(from(get("/api/me")).cookie(cookie(session))).andExpect(status().isUnauthorized());
    }

    @Test
    void aDeletedUserCannotComeBackWithANewLink() throws Exception {
        signIn("ann@example.com");
        jdbc.getJdbcTemplate().update("UPDATE users SET deleted_at = now()");
        askForLink("ann@example.com");

        MvcResult result = verify(lastToken());

        assertThat(sessionCookieOf(result)).isNull();
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/?login=expired");
    }

    @Test
    void aMailerThatFailsLooksLikeOneThatWorks() throws Exception {
        mailer.failing(true);

        MvcResult result = askForLink("ann@example.com");

        assertThat(result.getResponse().getStatus()).isEqualTo(202);
        assertThat(result.getResponse().getContentAsString()).isEqualTo("{\"status\":\"sent\"}");
    }

    @Test
    void devSignInIsRefusedAnAddressThatIsNotOne() throws Exception {
        mvc.perform(from(post("/api/auth/dev")).contentType("application/json").content("{\"email\":\"nope\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("Set-Cookie"));
    }
}
