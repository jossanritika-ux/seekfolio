package design.seekfolio.accounts;

import java.time.Duration;

import design.seekfolio.security.LogCapture;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Sign-in handles three kinds of secret: an email address, an emailed token and a session cookie (and
 * the CSRF value derived from it). With every framework logger raised to DEBUG, none of them may
 * appear in any log line or stack trace, on success or on any failure. The canary address is also
 * what a failing mailer puts in its exception message, as a real SMTP client does.
 */
class AccountsLogHygieneIT extends AccountsIntegrationTest {

    private static final String LOCAL_PART = "canary-login-7d41";
    private static final String EMAIL = LOCAL_PART + "@example.com";
    private static final String AGENT = "CANARY-AGENT-9c2e";

    @Test
    void noAddressTokenCookieOrCsrfValueReachesALogAtDebug() throws Exception {
        try (LogCapture logs = new LogCapture("design.seekfolio", "org.springframework", "org.postgresql",
                "com.zaxxer.hikari", "org.flywaydb")) {
            askForLink(EMAIL);
            String token = lastToken();
            // Both halves of the emailed link: opening it (the token in the query string, which is what a
            // logger could print) and the confirm page's POST, which is what spends it.
            confirmPage(token);
            MvcResult verified = mvc.perform(from(post("/api/auth/email/verify"))
                    .contentType(org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED)
                    .param("token", token)
                    .header("User-Agent", AGENT)).andReturn();
            String session = sessionCookieOf(verified);
            MvcResult me = mvc.perform(from(get("/api/me")).cookie(cookie(session))).andReturn();
            String csrf = com.jayway.jsonpath.JsonPath.read(me.getResponse().getContentAsString(), "$.csrf");

            // The failures: a used link, a forged cookie, a missing CSRF header, a mailer that fails, dev sign-in.
            verify(token);
            String forged = (session.charAt(0) == 'A' ? "B" : "A") + session.substring(1);
            mvc.perform(from(get("/api/me")).cookie(cookie(forged)));
            mvc.perform(from(post("/api/auth/logout")).cookie(cookie(session)));
            mailer.failing(true);
            askForLink(EMAIL);
            mailer.failing(false);
            for (int i = 0; i < 6; i++) {
                askForLink(EMAIL);
            }
            mvc.perform(from(post("/api/auth/dev")).contentType("application/json").content("{\"email\":\"" + EMAIL + "\"}"));
            mvc.perform(from(post("/api/auth/logout")).cookie(cookie(session)).header("X-SeekFolio-CSRF", csrf));
            clock.advance(Duration.ofDays(40));
            mvc.perform(from(get("/api/me")).cookie(cookie(session)));

            String text = logs.text();
            assertThat(text).as("the scan saw the requests").contains("sign-in link not sent");
            assertThat(text).doesNotContain(LOCAL_PART, EMAIL, token, session, forged, csrf, AGENT);
        }
    }
}
