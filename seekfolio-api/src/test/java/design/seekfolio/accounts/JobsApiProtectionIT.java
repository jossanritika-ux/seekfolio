package design.seekfolio.accounts;

import java.time.Duration;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The jobs API and the contacts proxy behind a sign-in, over the real security chain and database:
 * 401 for an anonymous caller before anything about the request is looked at, unchanged answers for a
 * signed-in one, the two request budgets (client address and user), and the CORS preflight as before.
 */
class JobsApiProtectionIT extends AccountsIntegrationTest {

    private static final String UNAUTHENTICATED = "{\"error\":\"unauthenticated\"}";

    @Autowired
    private ApplicationContext context;

    @Test
    void anAnonymousListIsRefused() throws Exception {
        mvc.perform(from(get("/api/jobs")))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json(UNAUTHENTICATED, true));
    }

    @Test
    void anAnonymousTextRequestIsRefusedWhateverTheId() throws Exception {
        // The same 401 for an id that exists, one that does not, and one that is not even well formed, so
        // the answer tells an anonymous caller nothing about ids.
        for (String id : new String[] {"gh-figma-1", "no-such-job", "bad id!", "a".repeat(101)}) {
            mvc.perform(from(get("/api/jobs/{id}", id)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().json(UNAUTHENTICATED, true));
        }
    }

    @Test
    void theContactsProxyIsRefusedToo() throws Exception {
        mvc.perform(from(get("/api/hunter")).param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json(UNAUTHENTICATED, true));
    }

    @Test
    void aSignedInUserGetsTheListTheTextAndTheContactsAnswer() throws Exception {
        Cookie session = cookie(signIn("ann@example.com"));

        mvc.perform(from(get("/api/jobs")).cookie(session)).andExpect(status().isOk());
        mvc.perform(from(get("/api/jobs/no-such-job")).cookie(session))
                .andExpect(status().isNotFound()).andExpect(content().json("{\"error\":\"not_found\"}", true));
        mvc.perform(from(get("/api/jobs/{id}", "bad id!")).cookie(session))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"error\":\"bad_id\"}", true));
        // The proxy is off by default: signed in, it answers as before.
        mvc.perform(from(get("/api/hunter")).param("domain", "figma.com").header("X-SeekFolio", "1").cookie(session))
                .andExpect(status().isServiceUnavailable()).andExpect(content().json("{\"error\":\"no_key\"}", true));
    }

    @Test
    void aSessionThatHasExpiredIsRefused() throws Exception {
        Cookie session = cookie(signIn("ann@example.com"));
        mvc.perform(from(get("/api/jobs")).cookie(session)).andExpect(status().isOk());

        clock.advance(Duration.ofDays(31));

        mvc.perform(from(get("/api/jobs")).cookie(session))
                .andExpect(status().isUnauthorized()).andExpect(content().json(UNAUTHENTICATED, true));
        mvc.perform(from(get("/api/jobs/no-such-job")).cookie(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void aSessionThatWasEndedIsRefused() throws Exception {
        String value = signIn("ann@example.com");
        sessions.revoke(value);

        mvc.perform(from(get("/api/jobs")).cookie(cookie(value))).andExpect(status().isUnauthorized());
    }

    @Test
    void aForgedCookieIsRefused() throws Exception {
        mvc.perform(from(get("/api/jobs")).cookie(cookie("A".repeat(43)))).andExpect(status().isUnauthorized());
        mvc.perform(from(get("/api/jobs")).cookie(cookie("not a token"))).andExpect(status().isUnauthorized());
    }

    @Test
    void theCorsPreflightIsAnsweredWithoutASessionAsBefore() throws Exception {
        mvc.perform(from(options("/api/jobs"))
                        .header("Origin", "http://localhost:8080")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "If-None-Match"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:8080"))
                .andExpect(header().string("Access-Control-Allow-Methods", "GET"));
        mvc.perform(from(options("/api/jobs"))
                        .header("Origin", "http://evil.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden());
    }

    @Test
    void aForwardedForHeaderIsStillIgnoredWhenNoProxyIsTrusted() throws Exception {
        // trust-forwarded is off: the budget is the connection's address, whatever the header claims.
        for (int i = 0; i < 30; i++) {
            Cookie session = TestSessions.signedIn(context, "user" + i + "@example.com");
            mvc.perform(from(get("/api/jobs")).header("X-Forwarded-For", "203.0.113." + i).cookie(session))
                    .andExpect(status().isOk());
        }

        mvc.perform(from(get("/api/jobs")).header("X-Forwarded-For", "203.0.113.200")
                        .cookie(TestSessions.signedIn(context, "another@example.com")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    void oneUserCannotSpreadRequestsOverManyAddresses() throws Exception {
        Cookie session = cookie(signIn("ann@example.com"));
        for (int i = 0; i < 30; i++) {
            mvc.perform(from(get("/api/jobs"), address + "." + i).cookie(session)).andExpect(status().isOk());
        }

        mvc.perform(from(get("/api/jobs"), address + ".99").cookie(session))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        mvc.perform(from(get("/api/jobs/no-such-job"), address + ".98").cookie(session))
                .andExpect(status().isTooManyRequests());

        // Another user, from a fresh address, is not held back by Ann's budget.
        mvc.perform(from(get("/api/jobs"), address + ".97").cookie(TestSessions.signedIn(context, "bob@example.com")))
                .andExpect(status().isOk());
    }
}
