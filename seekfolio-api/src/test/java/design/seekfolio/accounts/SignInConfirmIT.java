package design.seekfolio.accounts;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The emailed link is not spendable by a {@code GET}. Opening it renders the confirm page and touches
 * nothing; only the plain form's {@code POST} spends the token and starts the session. That closes two
 * holes at once: login CSRF (a {@code SameSite=Lax} cookie rides a top-level {@code GET}, so an
 * attacker's link used to sign the victim into the attacker's account) and mail scanners, which follow
 * every link in a message and used to spend the one-time token before the person clicked.
 */
class SignInConfirmIT extends AccountsIntegrationTest {

    private static final String ORIGIN = "http://localhost:8080";

    @Test
    void openingTheLinkSpendsNothingAndStartsNoSession() throws Exception {
        askForLink("ann@example.com");
        String token = lastToken();

        MvcResult opened = confirmPage(token);

        assertThat(opened.getResponse().getStatus()).isEqualTo(200);
        assertThat(sessionCookieOf(opened)).as("a GET never signs anyone in").isNull();
        assertThat(opened.getResponse().getHeaders("Set-Cookie")).isEmpty();
        assertThat(tokenSpent()).as("a GET does not mark the token used").isFalse();
        // And the link still works afterwards, which is the mail-scanner case.
        assertThat(sessionCookieOf(verify(token))).isNotNull();
    }

    @Test
    void openingItRepeatedlyLikeAScannerDoesThenPressingTheButtonStillSignsIn() throws Exception {
        askForLink("ann@example.com");
        String token = lastToken();

        for (int i = 0; i < 5; i++) {
            assertThat(confirmPage(token).getResponse().getStatus()).isEqualTo(200);
        }
        assertThat(tokenSpent()).isFalse();

        MvcResult signedIn = verify(token);

        assertThat(signedIn.getResponse().getStatus()).isEqualTo(302);
        assertThat(signedIn.getResponse().getHeader("Location")).isEqualTo("/?app");
        assertThat(sessionCookieOf(signedIn)).isNotNull();
    }

    @Test
    void theConfirmPageNeedsNoScriptAndNamesOnlyAMaskedAddress() throws Exception {
        askForLink("ann@example.com");
        String token = lastToken();

        String body = confirmPage(token).getResponse().getContentAsString();

        assertThat(body).as("the whole control is a plain form, so script-off behaves the same")
                .contains("<form method=\"post\" action=\"/api/auth/email/verify\">")
                .contains("<input type=\"hidden\" name=\"token\" value=\"" + token + "\">")
                .contains("type=\"submit\"");
        assertThat(body).as("no script at all, and no analytics")
                .doesNotContain("<script", "clarity", "cloudflareinsights");
        assertThat(body).as("the site's own stylesheets, by absolute path")
                .contains("/tokens.css", "/styles.css");
        assertThat(body).contains("a•••@example.com");
        assertThat(body).as("never the whole address").doesNotContain("ann@example.com");
        assertThat(confirmPage(token).getResponse().getContentType()).isEqualTo("text/html;charset=UTF-8");
    }

    @Test
    void theConfirmPageIsNeverCachedReferredOrFramedAndMayNotRunScript() throws Exception {
        askForLink("ann@example.com");

        MvcResult opened = confirmPage(lastToken());

        assertThat(opened.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(opened.getResponse().getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(opened.getResponse().getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(opened.getResponse().getHeader("Content-Security-Policy"))
                .contains("default-src 'none'", "form-action 'self'", "frame-ancestors 'none'")
                .doesNotContain("script-src");
    }

    @Test
    void aSecondPostFailsNeutrally() throws Exception {
        askForLink("ann@example.com");
        String token = lastToken();
        assertThat(sessionCookieOf(verify(token))).isNotNull();

        MvcResult second = verify(token);

        assertThat(second.getResponse().getStatus()).isEqualTo(302);
        assertThat(second.getResponse().getHeader("Location")).isEqualTo("/?login=expired");
        assertThat(sessionCookieOf(second)).isNull();
    }

    @Test
    void anExpiredTokenFailsNeutrallyOnBothTheGetAndThePost() throws Exception {
        askForLink("ann@example.com");
        String token = lastToken();

        clock.advance(Duration.ofMinutes(16));

        assertThat(confirmPage(token).getResponse().getContentAsString())
                .contains("This link has expired or has already been used. Ask for a new one.");
        MvcResult posted = verify(token);
        assertThat(posted.getResponse().getHeader("Location")).isEqualTo("/?login=expired");
        assertThat(sessionCookieOf(posted)).isNull();
    }

    @Test
    void anUnknownAndAUsedTokenRenderTheSamePageByteForByte() throws Exception {
        askForLink("ann@example.com");
        String used = lastToken();
        verify(used);
        String unknown = TokenHasher.newToken();

        MvcResult onUsed = confirmPage(used);
        MvcResult onUnknown = confirmPage(unknown);
        MvcResult onGarbage = confirmPage("nope");

        assertThat(onUnknown.getResponse().getContentAsString())
                .isEqualTo(onUsed.getResponse().getContentAsString())
                .isEqualTo(onGarbage.getResponse().getContentAsString());
        assertThat(onUnknown.getResponse().getStatus()).isEqualTo(onUsed.getResponse().getStatus()).isEqualTo(200);
        assertThat(onUnknown.getResponse().getHeaderNames())
                .containsExactlyInAnyOrderElementsOf(onUsed.getResponse().getHeaderNames());
        assertThat(onUsed.getResponse().getContentAsString()).doesNotContain("ann@example.com", "a•••@");
    }

    @Test
    void aFormPostFromAnotherSiteIsRefusedAndSpendsNothing() throws Exception {
        askForLink("ann@example.com");
        String token = lastToken();

        for (String[] headers : new String[][] {
                {"Origin", "https://attacker.example"},
                {"Sec-Fetch-Site", "cross-site"},
                {"Sec-Fetch-Site", "same-site"}}) {
            MvcResult result = mvc.perform(from(post("/api/auth/email/verify"))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .param("token", token)
                    .header(headers[0], headers[1])).andReturn();

            assertThat(result.getResponse().getStatus()).as(headers[1]).isEqualTo(403);
            assertThat(result.getResponse().getContentAsString()).isEqualTo("{\"error\":\"csrf\"}");
            assertThat(sessionCookieOf(result)).isNull();
            assertThat(tokenSpent()).as("a refused POST spends nothing").isFalse();
        }
    }

    @Test
    void theConfirmPagesOwnPostIsAcceptedWithItsOriginAndFetchMetadata() throws Exception {
        askForLink("ann@example.com");

        MvcResult result = mvc.perform(from(post("/api/auth/email/verify"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("token", lastToken())
                .header("Origin", ORIGIN)
                .header("Sec-Fetch-Site", "same-origin")).andReturn();

        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/?app");
        assertThat(sessionCookieOf(result)).isNotNull();
    }

    @Test
    void theRateLimitStillAppliesToTheConfirmPost() throws Exception {
        MvcResult last = null;
        for (int i = 0; i < 25; i++) {
            last = mvc.perform(from(post("/api/auth/email/verify"))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .param("token", TokenHasher.newToken())).andReturn();
        }

        assertThat(last.getResponse().getStatus()).isEqualTo(429);
        assertThat(Long.parseLong(last.getResponse().getHeader("Retry-After"))).isPositive();
        assertThat(last.getResponse().getContentAsString()).isEqualTo("{\"error\":\"rate_limited\"}");
    }

    @Test
    void theRateLimitStillAppliesToOpeningTheLink() throws Exception {
        MvcResult last = null;
        for (int i = 0; i < 25; i++) {
            last = mvc.perform(from(get("/api/auth/email/verify?token={token}", TokenHasher.newToken()))).andReturn();
        }

        assertThat(last.getResponse().getStatus()).isEqualTo(429);
        assertThat(last.getResponse().getContentAsString()).isEqualTo("{\"error\":\"rate_limited\"}");
    }

    @Test
    void signingInFromTheConfirmPageWhileAlreadySignedInIsNotTakenForCsrf() throws Exception {
        // The confirm page cannot send CsrfHeaderFilter's header (it has no script), and this request
        // does carry a session cookie, so the exemption has to hold or signing in again would be a 403.
        String first = signIn("ann@example.com");
        askForLink("ann@example.com");

        MvcResult again = verify(lastToken(), cookie(first));

        assertThat(again.getResponse().getStatus()).isEqualTo(302);
        assertThat(sessionCookieOf(again)).isNotNull().isNotEqualTo(first);
    }

    @Test
    void theAddressIsMaskedToOneCharacterAndTheDomain() {
        assertThat(SignInConfirmPage.mask("ann@example.com")).isEqualTo("a•••@example.com");
        assertThat(SignInConfirmPage.mask("a@example.com")).isEqualTo("a•••@example.com");
        assertThat(SignInConfirmPage.mask("averylonglocalpart@example.com")).isEqualTo("a•••@example.com");
        assertThat(SignInConfirmPage.mask("@example.com")).isEqualTo("•••");
        assertThat(SignInConfirmPage.mask("nonsense")).isEqualTo("•••");
    }
}
