package design.seekfolio.accounts;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponentsBuilder;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Google sign-in against a WireMock stand-in for Google (its discovery document, token endpoint and signing
 * keys), the real security chain and a real PostgreSQL. Nothing here reaches the real Google. The ID tokens
 * are signed by a key generated for the test and published on the stand-in's JWKS endpoint.
 */
@SpringBootTest(properties = {
        "seekfolio.accounts.dev-sign-in-enabled=true",
        "seekfolio.accounts.google.client-id=test-client-id",
        "seekfolio.accounts.google.client-secret=test-client-secret",
        "logging.level.org.springframework.test.web.servlet.TestDispatcherServlet=INFO"
})
@AutoConfigureMockMvc
@Import(AccountsIntegrationTest.TestBeans.class)
class GoogleSignInIT extends AccountsIntegrationTest {

    @Autowired
    private GoogleSignInHandler handler;

    private static final String CLIENT_ID = "test-client-id";
    private static final String SUBJECT = "google-subject-1";

    private static final WireMockServer GOOGLE = new WireMockServer(WireMockConfiguration.options().dynamicPort().bindAddress("127.0.0.1"));
    private static final RSAKey KEY = newKey("test-key");
    private static final RSAKey OTHER_KEY = newKey("test-key");

    static {
        GOOGLE.start();
    }

    @DynamicPropertySource
    static void google(DynamicPropertyRegistry registry) {
        registry.add("seekfolio.accounts.google.issuer", GoogleSignInIT::issuer);
    }

    @AfterAll
    static void stopGoogle() {
        GOOGLE.stop();
    }

    private static String issuer() {
        return "http://127.0.0.1:" + GOOGLE.port();
    }

    private static RSAKey newKey(String id) {
        try {
            return new RSAKeyGenerator(2048).keyID(id).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** What the person's browser holds between the redirect to Google and the redirect back. */
    private record Started(String state, String nonce, String challenge, Cookie stateCookie, Map<String, String> query) {
    }

    @BeforeEach
    void standInForGoogle() throws Exception {
        GOOGLE.resetAll();
        GOOGLE.stubFor(WireMock.get(urlEqualTo("/.well-known/openid-configuration")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody("""
                        {"issuer":"%1$s","authorization_endpoint":"%1$s/authorize","token_endpoint":"%1$s/token",
                         "jwks_uri":"%1$s/jwks","userinfo_endpoint":"%1$s/userinfo","response_types_supported":["code"],
                         "subject_types_supported":["public"],"id_token_signing_alg_values_supported":["RS256"],
                         "code_challenge_methods_supported":["S256"]}
                        """.formatted(issuer()))));
        GOOGLE.stubFor(WireMock.get(urlEqualTo("/jwks")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody(new JWKSet(KEY.toPublicJWK()).toString())));
    }

    // ---- the happy paths -----------------------------------------------------------------------------

    @Test
    void theStartRedirectsToGoogleWithStateNonceAndPkce() throws Exception {
        MvcResult result = mvc.perform(from(get("/api/auth/google"))).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        URI location = URI.create(result.getResponse().getHeader("Location"));
        assertThat(location.toString()).startsWith(issuer() + "/authorize?");
        Map<String, String> query = query(location);
        assertThat(query).containsEntry("response_type", "code")
                .containsEntry("client_id", CLIENT_ID)
                .containsEntry("scope", "openid email")
                .containsEntry("code_challenge_method", "S256")
                .containsEntry("redirect_uri", "http://localhost:8080/api/auth/google/callback");
        assertThat(query.get("state")).hasSizeGreaterThanOrEqualTo(20);
        assertThat(query.get("nonce")).hasSizeGreaterThanOrEqualTo(20);
        assertThat(query.get("code_challenge")).hasSizeGreaterThanOrEqualTo(40);
        assertThat(query).doesNotContainKey("client_secret");
        Cookie state = result.getResponse().getCookie("seekfolio_google_state");
        assertThat(state).isNotNull();
        assertThat(state.getValue()).isEqualTo(query.get("state"));
        assertThat(state.isHttpOnly()).isTrue();
        assertThat(result.getResponse().getHeader("Set-Cookie")).contains("SameSite=Lax");
        assertThat(result.getRequest().getSession(false)).as("no HTTP session").isNull();
    }

    @Test
    void aSignInCreatesTheUserAndStartsOurOwnSession() throws Exception {
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of("email", "Ann@Example.com")));

        MvcResult callback = callback(started, started.state(), "the-code");

        assertThat(callback.getResponse().getStatus()).isEqualTo(302);
        assertThat(callback.getResponse().getHeader("Location")).isEqualTo("/?app");
        String session = sessionCookieOf(callback);
        assertThat(session).hasSize(43);
        assertThat(callback.getResponse().getHeader("Set-Cookie")).doesNotContain("JSESSIONID");
        assertThat(callback.getRequest().getSession(false)).as("no HTTP session").isNull();
        mvc.perform(from(get("/api/me")).cookie(cookie(session)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("ann@example.com"));
        assertThat(jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM users WHERE email = 'ann@example.com' AND email_verified_at IS NOT NULL", Long.class)).isEqualTo(1);
        assertThat(jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM user_identities WHERE provider = 'google' AND provider_subject = ?", Long.class, SUBJECT)).isEqualTo(1);
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM sessions", Long.class)).isEqualTo(1);
    }

    @Test
    void theTokenRequestCarriesTheCodeAndTheVerifierThatMatchesTheChallenge() throws Exception {
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of()));

        callback(started, started.state(), "the-code");

        List<LoggedRequest> requests = GOOGLE.findAll(postRequestedFor(urlEqualTo("/token")));
        assertThat(requests).hasSize(1);
        Map<String, String> form = form(requests.get(0).getBodyAsString());
        assertThat(form).containsEntry("grant_type", "authorization_code").containsEntry("code", "the-code")
                .containsEntry("redirect_uri", "http://localhost:8080/api/auth/google/callback");
        assertThat(sha256Url(form.get("code_verifier"))).isEqualTo(started.challenge());
        // The client authenticates with its secret (HTTP Basic), which never travels in a URL.
        String basic = requests.get(0).getHeader("Authorization");
        assertThat(basic).startsWith("Basic ");
        assertThat(new String(Base64.getDecoder().decode(basic.substring(6)), StandardCharsets.UTF_8))
                .isEqualTo("test-client-id:test-client-secret");
        GOOGLE.verify(0, WireMock.getRequestedFor(urlEqualTo("/userinfo")));
    }

    @Test
    void theSameGoogleSubjectSignsInToTheSameUser() throws Exception {
        String first = signInWithGoogle(Map.of("email", "ann@example.com"));
        String second = signInWithGoogle(Map.of("email", "ann@example.com"));
        // Google lets a person change their address: the subject, not the address, finds the account.
        String third = signInWithGoogle(Map.of("email", "ann.new@example.com"));

        assertThat(List.of(first, second, third)).doesNotHaveDuplicates();
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM users", Long.class)).isEqualTo(1);
        mvc.perform(from(get("/api/me")).cookie(cookie(third))).andExpect(jsonPath("$.email").value("ann@example.com"));
    }

    @Test
    void anAddressAlreadyRegisteredByEmailLinkIsLinkedToTheSameUser() throws Exception {
        String viaEmail = signIn("ann@example.com");
        String userId = com.jayway.jsonpath.JsonPath.read(
                mvc.perform(from(get("/api/me")).cookie(cookie(viaEmail))).andReturn().getResponse().getContentAsString(), "$.id");

        String viaGoogle = signInWithGoogle(Map.of("email", "ann@example.com"));

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM users", Long.class)).isEqualTo(1);
        assertThat(jdbc.getJdbcTemplate().queryForList("SELECT provider FROM user_identities ORDER BY provider", String.class))
                .containsExactly("email", "google");
        mvc.perform(from(get("/api/me")).cookie(cookie(viaGoogle))).andExpect(jsonPath("$.id").value(userId));
    }

    @Test
    void aDifferentAddressIsADifferentUserEvenWithTheSameName() throws Exception {
        signIn("ann@example.com");

        signInWithGoogle(Map.of("email", "ann.other@example.com", "name", "Ann"));

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM users", Long.class)).isEqualTo(2);
    }

    @Test
    void theSessionTheBrowserHeldBeforeEndsWithTheSignIn() throws Exception {
        String before = signIn("ann@example.com");
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of("email", "ann@example.com")));

        MvcResult callback = callback(started, started.state(), "code", cookie(before));

        String after = sessionCookieOf(callback);
        assertThat(after).isNotNull().isNotEqualTo(before);
        mvc.perform(from(get("/api/me")).cookie(cookie(before))).andExpect(status().isUnauthorized());
        mvc.perform(from(get("/api/me")).cookie(cookie(after))).andExpect(status().isOk());
    }

    // ---- every refusal ends at /?login=failed with no session -----------------------------------------

    @Test
    void anUnverifiedAddressIsRejectedAndCreatesNobody() throws Exception {
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of("email_verified", false)));

        assertRefused(callback(started, started.state(), "code"));
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM users", Long.class)).isZero();
    }

    @Test
    void aTokenWithNoVerifiedClaimOrNoAddressIsRejected() throws Exception {
        Started noClaim = start();
        stubToken(idToken(noClaim.nonce(), Map.of("email_verified", NULL)));
        assertRefused(callback(noClaim, noClaim.state(), "code"));

        Started noEmail = start();
        stubToken(idToken(noEmail.nonce(), Map.of("email", NULL)));
        assertRefused(callback(noEmail, noEmail.state(), "code"));

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM users", Long.class)).isZero();
    }

    @Test
    void aWrongStateIsRejected() throws Exception {
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of()));

        assertRefused(callback(started, "not-the-state", "code"));
        GOOGLE.verify(0, postRequestedFor(urlEqualTo("/token")));
    }

    @Test
    void aCallbackFromABrowserThatDidNotStartTheSignInIsRejected() throws Exception {
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of()));

        // The right state, but no cookie: someone else's browser (a forged link followed by a victim).
        MvcResult result = mvc.perform(from(get("/api/auth/google/callback")).param("code", "code").param("state", started.state()))
                .andReturn();

        assertRefused(result);
        GOOGLE.verify(0, postRequestedFor(urlEqualTo("/token")));
    }

    @Test
    void aStateIsUsedOnce() throws Exception {
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of()));
        assertThat(sessionCookieOf(callback(started, started.state(), "code"))).isNotNull();

        assertRefused(callback(started, started.state(), "code"));
    }

    @Test
    void aWrongNonceIsRejected() throws Exception {
        Started started = start();
        stubToken(idToken("a-nonce-from-another-sign-in", Map.of()));

        assertRefused(callback(started, started.state(), "code"));
    }

    @Test
    void aBadSignatureIsRejected() throws Exception {
        Started started = start();
        stubToken(sign(OTHER_KEY, claims(started.nonce(), Map.of())));

        assertRefused(callback(started, started.state(), "code"));
    }

    @Test
    void anExpiredIdTokenIsRejected() throws Exception {
        Started started = start();
        long hourAgo = Instant.now().minusSeconds(3600).getEpochSecond();
        stubToken(idToken(started.nonce(), Map.of("exp", hourAgo, "iat", hourAgo - 3600)));

        assertRefused(callback(started, started.state(), "code"));
    }

    @Test
    void aWrongAudienceIsRejected() throws Exception {
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of("aud", "someone-elses-client-id")));

        assertRefused(callback(started, started.state(), "code"));
    }

    @Test
    void aWrongIssuerIsRejected() throws Exception {
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of("iss", "https://evil.example.com")));

        assertRefused(callback(started, started.state(), "code"));
    }

    @Test
    void anUnsignedTokenIsRejected() throws Exception {
        Started started = start();
        String unsigned = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8))
                + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(claims(started.nonce(), Map.of()).toString().getBytes(StandardCharsets.UTF_8)) + ".";
        stubToken(unsigned);

        assertRefused(callback(started, started.state(), "code"));
    }

    @Test
    void googleRefusingTheCodeIsRejected() throws Exception {
        Started started = start();
        GOOGLE.stubFor(WireMock.post(urlEqualTo("/token")).willReturn(aResponse().withStatus(400)
                .withHeader("Content-Type", "application/json").withBody("{\"error\":\"invalid_grant\"}")));

        assertRefused(callback(started, started.state(), "code"));
    }

    @Test
    void thePersonDecliningAtGoogleIsRejected() throws Exception {
        Started started = start();

        MvcResult result = mvc.perform(from(get("/api/auth/google/callback")).cookie(started.stateCookie())
                .param("error", "access_denied").param("state", started.state())).andReturn();

        assertRefused(result);
    }

    @Test
    void aDeletedAccountCannotSignInWithGoogle() throws Exception {
        signInWithGoogle(Map.of("email", "ann@example.com"));
        jdbc.getJdbcTemplate().update("UPDATE users SET deleted_at = now()");
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of("email", "ann@example.com")));

        assertRefused(callback(started, started.state(), "code"));
    }

    @Test
    void googleBeingDownSendsTheBrowserBackWithoutBreakingTheApplication() throws Exception {
        GOOGLE.resetAll();
        GOOGLE.stubFor(WireMock.get(urlEqualTo("/.well-known/openid-configuration")).willReturn(aResponse().withStatus(503)));
        handler.forgetDiscovery();

        MvcResult result = mvc.perform(from(get("/api/auth/google"))).andReturn();

        assertRefused(result);
        mvc.perform(from(get("/api/me"))).andExpect(status().isUnauthorized());
    }

    // ---- the rest of the chain is as it was -----------------------------------------------------------

    @Test
    void theApiStillAnswers401AsJsonAndSpringsOwnLoginPageIsNotThere() throws Exception {
        mvc.perform(from(get("/api/me"))).andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"error\":\"unauthenticated\"}", true));
        assertThat(mvc.perform(from(get("/login"))).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(from(get("/api/auth/nothing"))).andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void theStateCookieIsClearedOnceTheSignInEnds() throws Exception {
        Started started = start();
        stubToken(idToken(started.nonce(), Map.of()));

        MvcResult callback = callback(started, started.state(), "code");

        assertThat(callback.getResponse().getHeaders("Set-Cookie")).anyMatch(h -> h.startsWith("seekfolio_google_state=;") && h.contains("Max-Age=0"));
    }

    // ---- helpers --------------------------------------------------------------------------------------

    /** The marker for a claim to leave out. */
    private static final Object NULL = new Object();

    private Started start() throws Exception {
        MvcResult result = mvc.perform(from(get("/api/auth/google"))).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        Map<String, String> query = query(URI.create(result.getResponse().getHeader("Location")));
        return new Started(query.get("state"), query.get("nonce"), query.get("code_challenge"),
                result.getResponse().getCookie("seekfolio_google_state"), query);
    }

    private MvcResult callback(Started started, String state, String code, Cookie... more) throws Exception {
        var request = from(get("/api/auth/google/callback")).cookie(started.stateCookie()).param("code", code).param("state", state);
        if (more.length > 0) {
            request.cookie(more);
        }
        return mvc.perform(request).andReturn();
    }

    private String signInWithGoogle(Map<String, Object> overrides) throws Exception {
        Started started = start();
        stubToken(idToken(started.nonce(), overrides));
        String session = sessionCookieOf(callback(started, started.state(), "code"));
        assertThat(session).as("the Google sign-in starts a session").isNotNull();
        return session;
    }

    private static void assertRefused(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/?login=failed");
        assertThat(sessionCookieOf(result)).as("no session").isNull();
        assertThat(result.getResponse().getHeaders("Set-Cookie")).noneMatch(h -> h.startsWith(COOKIE_NAME + "=") && !h.contains("Max-Age=0"));
        assertThat(result.getResponse().getContentAsString()).isEmpty();
        assertThat(result.getRequest().getSession(false)).as("no HTTP session").isNull();
    }

    private void stubToken(String idToken) {
        GOOGLE.stubFor(WireMock.post(urlEqualTo("/token")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody("{\"access_token\":\"an-access-token\",\"token_type\":\"Bearer\",\"expires_in\":3600,\"id_token\":\""
                        + idToken + "\"}")));
    }

    private static JWTClaimsSet claims(String nonce, Map<String, Object> overrides) {
        Instant now = Instant.now();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", issuer());
        claims.put("sub", SUBJECT);
        claims.put("aud", CLIENT_ID);
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.plusSeconds(3600).getEpochSecond());
        claims.put("nonce", nonce);
        claims.put("email", "ann@example.com");
        claims.put("email_verified", true);
        for (Map.Entry<String, Object> override : overrides.entrySet()) {
            if (override.getValue() == NULL) {
                claims.remove(override.getKey());
            } else {
                claims.put(override.getKey(), override.getValue());
            }
        }
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder();
        claims.forEach((name, value) -> {
            if (name.equals("iat") || name.equals("exp")) {
                builder.claim(name, new Date(((Number) value).longValue() * 1000));
            } else {
                builder.claim(name, value);
            }
        });
        return builder.build();
    }

    private static String idToken(String nonce, Map<String, Object> overrides) {
        return sign(KEY, claims(nonce, overrides));
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, String> query(URI uri) {
        Map<String, String> query = new LinkedHashMap<>();
        UriComponentsBuilder.fromUri(uri).build().getQueryParams()
                .forEach((name, values) -> query.put(name, java.net.URLDecoder.decode(values.get(0), StandardCharsets.UTF_8)));
        return query;
    }

    private static Map<String, String> form(String body) {
        Map<String, String> form = new LinkedHashMap<>();
        for (String pair : body.split("&")) {
            String[] parts = pair.split("=", 2);
            form.put(java.net.URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    parts.length > 1 ? java.net.URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "");
        }
        return form;
    }

    private static String sha256Url(String verifier) throws Exception {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    }
}
