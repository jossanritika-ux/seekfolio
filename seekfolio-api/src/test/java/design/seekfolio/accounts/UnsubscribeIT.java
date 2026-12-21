package design.seekfolio.accounts;

import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The unsubscribe link of an alert email, followed the way a mail client or a person follows it. */
class UnsubscribeIT extends AlertIntegrationTest {

    private static final Pattern LINK = Pattern.compile("/api/alerts/unsubscribe\\?token=([A-Za-z0-9_.-]+)");

    private UserId ann;

    /** Makes the alert mail for Ann and returns the token in its link. */
    private String alertToken() {
        ann = user("ann@example.com", "DAILY", null);
        search(ann, "designers", "{\"titles\":[\"designer\"]}");
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());
        alerts.runAfterCrawl(NOW);
        Matcher matcher = LINK.matcher(mailer.sent().get(0).headers().get("List-Unsubscribe"));
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    @Test
    void theMailCarriesBothUnsubscribeHeadersAndTheLinkInItsBody() {
        String token = alertToken();

        Mailer.MailMessage mail = mailer.sent().get(0);
        assertThat(mail.headers().get("List-Unsubscribe")).isEqualTo("<http://localhost:8080/api/alerts/unsubscribe?token=" + token + ">");
        assertThat(mail.headers().get("List-Unsubscribe-Post")).isEqualTo("List-Unsubscribe=One-Click");
        assertThat(mail.textBody()).contains("http://localhost:8080/api/alerts/unsubscribe?token=" + token);
    }

    @Test
    void theSignedLinkSwitchesAlertsOffWithoutASession() throws Exception {
        String token = alertToken();
        assertThat(frequencyOf(ann)).isEqualTo("DAILY");

        mvc.perform(from(get("/api/alerts/unsubscribe?token={token}", token)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("unsubscribed")));

        assertThat(frequencyOf(ann)).isEqualTo("OFF");
        // And the next run mails this user nothing.
        mailer.clear();
        store(AlertJobs.job().id("gh-acme-2").title("UX Designer").firstSeenAt(NOW.plusSeconds(30)).build());
        clock.advance(Duration.ofDays(2));
        assertThat(alerts.runAfterCrawl(NOW.plus(Duration.ofDays(2)))).isZero();
        assertThat(mailer.sent()).isEmpty();
    }

    @Test
    void theOneClickPostAMailClientSendsDoesTheSameWithNoSessionAndNoCsrfHeader() throws Exception {
        String token = alertToken();

        mvc.perform(from(post("/api/alerts/unsubscribe?token={token}", token))
                        .contentType("application/x-www-form-urlencoded").content("List-Unsubscribe=One-Click"))
                .andExpect(status().isOk());

        assertThat(frequencyOf(ann)).isEqualTo("OFF");
    }

    @Test
    void aSignedInBrowserDoesNotNeedTheCsrfHeaderForItEither() throws Exception {
        String token = alertToken();
        Cookie session = cookie(signIn("ann@example.com"));

        mvc.perform(from(post("/api/alerts/unsubscribe?token={token}", token)).cookie(session))
                .andExpect(status().isOk());

        assertThat(frequencyOf(ann)).isEqualTo("OFF");
    }

    @Test
    void aTamperedTokenChangesNothing() throws Exception {
        String token = alertToken();
        int dot = token.indexOf('.');
        String[] tampered = {
                token.substring(0, dot + 1) + (token.charAt(dot + 1) == 'A' ? 'B' : 'A') + token.substring(dot + 2),
                (token.charAt(0) == 'A' ? 'B' : 'A') + token.substring(1),
                token + "x",
                token.substring(0, dot),
                "garbage",
                "%00",
                "a.b",
        };
        for (String bad : tampered) {
            mvc.perform(from(get("/api/alerts/unsubscribe").param("token", bad)))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().json("{\"error\":\"invalid_link\"}", true));
            mvc.perform(from(post("/api/alerts/unsubscribe").param("token", bad))).andExpect(status().isBadRequest());
        }
        mvc.perform(from(get("/api/alerts/unsubscribe"))).andExpect(status().isBadRequest());
        mvc.perform(from(get("/api/alerts/unsubscribe").param("token", ""))).andExpect(status().isBadRequest());

        assertThat(frequencyOf(ann)).isEqualTo("DAILY");
    }

    @Test
    void anExpiredTokenChangesNothing() throws Exception {
        String token = alertToken();
        clock.advance(UnsubscribeTokens.LIFETIME.plusSeconds(1));

        mvc.perform(from(get("/api/alerts/unsubscribe?token={token}", token)))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"invalid_link\"}", true));

        assertThat(frequencyOf(ann)).isEqualTo("DAILY");
    }

    @Test
    void aTokenForSomeoneElsesIdNeedsTheKeySoOneUserCannotSwitchOffAnother() throws Exception {
        alertToken();
        UserId bob = user("bob@example.com", "DAILY", null);
        // A token as the first user's mail has, but with Bob's id swapped in and the old signature kept.
        String token = mailer.sent().get(0).headers().get("List-Unsubscribe");
        String payload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                java.nio.ByteBuffer.allocate(24).putLong(bob.value().getMostSignificantBits())
                        .putLong(bob.value().getLeastSignificantBits()).putLong(clock.instant().plus(UnsubscribeTokens.LIFETIME).getEpochSecond()).array());
        String forged = payload + token.substring(token.indexOf('.'), token.length() - 1);

        mvc.perform(from(get("/api/alerts/unsubscribe?token={token}", forged))).andExpect(status().isBadRequest());

        assertThat(frequencyOf(bob)).isEqualTo("DAILY");
    }

    @Test
    void aValidLinkForAUserWhoIsGoneAnswersTheSameAndChangesNothingElse() throws Exception {
        String token = alertToken();
        jdbc.getJdbcTemplate().update("UPDATE users SET deleted_at = now() WHERE id = ?", ann.value());
        UserId bob = user("bob@example.com", "DAILY", null);

        mvc.perform(from(get("/api/alerts/unsubscribe?token={token}", token))).andExpect(status().isOk());

        assertThat(frequencyOf(bob)).isEqualTo("DAILY");
        assertThat(frequencyOf(ann)).isEqualTo("DAILY");
    }
}
