package design.seekfolio.accounts;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The email-link sign-in from the first request to logout, against the real chain and database. */
class AuthFlowIT extends AccountsIntegrationTest {

    @Test
    void requestLinkVerifyMeLogout() throws Exception {
        mvc.perform(from(post("/api/auth/email")).contentType("application/json").content("{\"email\":\"Ann@Example.com \"}"))
                .andExpect(status().isAccepted())
                .andExpect(content().json("{\"status\":\"sent\"}", true));
        assertThat(mailer.sent()).hasSize(1);
        assertThat(mailer.sent().get(0).to()).isEqualTo("ann@example.com");

        MvcResult verified = verify(lastToken());

        assertThat(verified.getResponse().getStatus()).isEqualTo(302);
        assertThat(verified.getResponse().getHeader("Location")).isEqualTo("/");
        String session = sessionCookieOf(verified);
        assertThat(session).hasSize(43);

        MvcResult me = mvc.perform(from(get("/api/me")).cookie(cookie(session)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("ann@example.com"))
                .andExpect(jsonPath("$.alertFrequency").value("OFF"))
                .andExpect(jsonPath("$.alertConsentAt").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andReturn();
        String csrf = com.jayway.jsonpath.JsonPath.read(me.getResponse().getContentAsString(), "$.csrf");

        mvc.perform(from(post("/api/auth/logout")).cookie(cookie(session)).header("X-SeekFolio-CSRF", csrf))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));

        mvc.perform(from(get("/api/me")).cookie(cookie(session)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"error\":\"unauthenticated\"}", true));
    }

    @Test
    void theCookieHasTheAgreedFlags() throws Exception {
        askForLink("ann@example.com");

        String header = verify(lastToken()).getResponse().getHeader("Set-Cookie");

        assertThat(header).startsWith("seekfolio_session=");
        assertThat(header).as("a __Host- cookie without Secure is dropped by browsers").doesNotContain("__Host-");
        assertThat(header).contains("; Path=/", "; HttpOnly", "; SameSite=Lax", "Max-Age=2592000");
        assertThat(header).doesNotContain("Domain");
        assertThat(header).as("Secure only when configured; the test configuration is plain-http development")
                .doesNotContain("Secure");
    }

    @Test
    void onlyHashesAreStored() throws Exception {
        askForLink("ann@example.com");
        String token = lastToken();
        String session = sessionCookieOf(verify(token));

        List<Map<String, Object>> tokens = jdbc.getJdbcTemplate().queryForList("SELECT token_hash, used_at, email FROM login_tokens");
        assertThat(tokens).hasSize(1);
        assertThat((byte[]) tokens.get(0).get("token_hash")).isEqualTo(TokenHasher.hash(token));
        assertThat(tokens.get(0).get("used_at")).isNotNull();

        List<byte[]> stored = jdbc.getJdbcTemplate().query("SELECT id_hash FROM sessions", (rs, row) -> rs.getBytes(1));
        assertThat(stored).hasSize(1);
        assertThat(stored.get(0)).isEqualTo(TokenHasher.hash(session)).isNotEqualTo(session.getBytes());
    }

    @Test
    void signingInCreatesTheUserOnceWithAVerifiedAddressAndAnEmailIdentity() throws Exception {
        signIn("ann@example.com");
        signIn("ann@example.com");

        assertThat(jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM users WHERE email = 'ann@example.com' AND email_verified_at IS NOT NULL", Long.class)).isEqualTo(1);
        assertThat(jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM user_identities WHERE provider = 'email' AND provider_subject = 'ann@example.com'", Long.class)).isEqualTo(1);
    }

    @Test
    void aSessionIdPlantedBeforeSignInIsWorthlessAfterIt() throws Exception {
        String planted = TokenHasher.newToken();
        askForLink("ann@example.com");

        MvcResult verified = verify(lastToken(), cookie(planted));

        String issued = sessionCookieOf(verified);
        assertThat(issued).isNotNull().isNotEqualTo(planted);
        mvc.perform(from(get("/api/me")).cookie(cookie(planted))).andExpect(status().isUnauthorized());
        mvc.perform(from(get("/api/me")).cookie(cookie(issued))).andExpect(status().isOk());
    }

    @Test
    void signingInAgainEndsTheSessionTheBrowserHeld() throws Exception {
        String first = signIn("ann@example.com");
        askForLink("ann@example.com");

        String second = sessionCookieOf(verify(lastToken(), cookie(first)));

        assertThat(second).isNotEqualTo(first);
        mvc.perform(from(get("/api/me")).cookie(cookie(first))).andExpect(status().isUnauthorized());
        mvc.perform(from(get("/api/me")).cookie(cookie(second))).andExpect(status().isOk());
    }

    @Test
    void aLinkThatDoesNotWorkSendsTheBrowserHomeWithNoCookie() throws Exception {
        for (String token : new String[] {TokenHasher.newToken(), "nope", "' OR '1'='1", ""}) {
            MvcResult result = mvc.perform(from(get("/api/auth/email/verify")).param("token", token)).andReturn();

            assertThat(result.getResponse().getStatus()).as(token).isEqualTo(302);
            assertThat(result.getResponse().getHeader("Location")).isEqualTo("/?login=expired");
            assertThat(result.getResponse().getHeaders("Set-Cookie")).isEmpty();
        }
        mvc.perform(from(get("/api/auth/email/verify"))).andExpect(header().string("Location", "/?login=expired"));
    }

    @Test
    void theVerifyAnswerKeepsTheTokenOutOfReferersAndCaches() throws Exception {
        askForLink("ann@example.com");

        MvcResult verified = verify(lastToken());

        assertThat(verified.getResponse().getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(verified.getResponse().getHeader("Cache-Control")).contains("no-store");
    }

    @Test
    void aBadAddressIs400AndNoMail() throws Exception {
        for (String email : new String[] {"", "not-an-address", "a@b", "a b@example.com", "x@y.z\\nBcc: a@b.co"}) {
            mvc.perform(from(post("/api/auth/email")).contentType("application/json").content("{\"email\":\"" + email + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().json("{\"error\":\"bad_email\"}", true));
        }
        mvc.perform(from(post("/api/auth/email")).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        assertThat(mailer.sent()).isEmpty();
    }

    @Test
    void devSignInSignsInWithoutAMail() throws Exception {
        MvcResult result = mvc.perform(from(post("/api/auth/dev")).contentType("application/json")
                .content("{\"email\":\"Dev@Example.com\"}")).andExpect(status().isOk()).andReturn();

        String session = sessionCookieOf(result);
        assertThat(session).isNotNull();
        assertThat(mailer.sent()).isEmpty();
        mvc.perform(from(get("/api/me")).cookie(cookie(session)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("dev@example.com"));
    }

}
