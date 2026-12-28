package design.seekfolio.accounts;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The real application (MockMvc, the real security chain, the real Flyway scripts) over a real
 * PostgreSQL, with a mailer that keeps what it was asked to send and a clock the test moves. One
 * container serves every subclass. Each test starts from empty account tables and uses its own client
 * address, so the in-memory per-address request limit of one test never reaches another.
 */
// MockMvc's own servlet class (the one that stands in for DispatcherServlet, which application.yml pins to
// INFO) prints the request URL with its query at DEBUG: pinned here the same way.
@SpringBootTest(properties = {
        "seekfolio.accounts.dev-sign-in-enabled=true",
        "logging.level.org.springframework.test.web.servlet.TestDispatcherServlet=INFO"
})
@AutoConfigureMockMvc
@Import(AccountsIntegrationTest.TestBeans.class)
abstract class AccountsIntegrationTest {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    /** The test configuration is plain-http development (secure-cookie false), so the cookie is not {@code __Host-}. */
    static final String COOKIE_NAME = SessionCookies.nameFor(false);

    private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]{43})");
    private static final AtomicInteger NEXT_ADDRESS = new AtomicInteger();

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    /** Keeps every mail; can be told to fail the next send the way an SMTP server that is down would. */
    static final class CapturingMailer implements Mailer {

        private final List<MailMessage> sent = new CopyOnWriteArrayList<>();
        private volatile boolean failing;
        private volatile String failingFor;

        @Override
        public void send(MailMessage message) {
            if (failing || message.to().equals(failingFor)) {
                throw new IllegalStateException("smtp down while sending to " + message.to());
            }
            sent.add(message);
        }

        List<MailMessage> sent() {
            return sent;
        }

        void failing(boolean failing) {
            this.failing = failing;
        }

        /** Fails only the sends to this address (null: none), as one bad recipient would. */
        void failingFor(String address) {
            this.failingFor = address;
        }

        void clear() {
            sent.clear();
        }
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        @Primary
        CapturingMailer capturingMailer() {
            return new CapturingMailer();
        }

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.parse("2026-12-20T10:00:00Z"));
        }
    }

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected NamedParameterJdbcTemplate jdbc;

    @Autowired
    protected CapturingMailer mailer;

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected SessionService sessions;

    protected String address;

    @BeforeEach
    void emptyAccountsAndPickAnAddress() {
        jdbc.getJdbcTemplate().update("DELETE FROM sessions");
        jdbc.getJdbcTemplate().update("DELETE FROM login_tokens");
        jdbc.getJdbcTemplate().update("DELETE FROM users");
        mailer.clear();
        mailer.failing(false);
        mailer.failingFor(null);
        int n = NEXT_ADDRESS.incrementAndGet();
        address = "10.1." + n / 250 + "." + (n % 250 + 1);
    }

    /** A request that arrives from {@link #address}. */
    protected MockHttpServletRequestBuilder from(MockHttpServletRequestBuilder request) {
        return from(request, address);
    }

    protected static MockHttpServletRequestBuilder from(MockHttpServletRequestBuilder request, String remote) {
        return request.with(r -> {
            r.setRemoteAddr(remote);
            return r;
        });
    }

    protected MvcResult askForLink(String email) throws Exception {
        return mvc.perform(from(post("/api/auth/email")).contentType("application/json")
                .content("{\"email\":\"" + email + "\"}")).andReturn();
    }

    /** The token in the last mail sent. */
    protected String lastToken() {
        Mailer.MailMessage message = mailer.sent().get(mailer.sent().size() - 1);
        Matcher matcher = TOKEN.matcher(message.textBody());
        assertThat(matcher.find()).as("the mail carries a link").isTrue();
        return matcher.group(1);
    }

    /**
     * Spends a link the way the confirm page does: the {@code POST} its plain form makes, with the token
     * in the body. Opening the link ({@link #confirmPage}) is a {@code GET} and spends nothing.
     */
    protected MvcResult verify(String token, Cookie... cookies) throws Exception {
        MockHttpServletRequestBuilder request = from(post("/api/auth/email/verify"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("token", token);
        if (cookies.length > 0) {
            request.cookie(cookies);
        }
        return mvc.perform(request).andReturn();
    }

    /** Opening the emailed link, as a browser or a mail scanner does: the token is in the query string. */
    protected MvcResult confirmPage(String token) throws Exception {
        return mvc.perform(from(get("/api/auth/email/verify?token={token}", token))).andReturn();
    }

    /** Whether the one live, unspent token in the table has been marked used. */
    protected boolean tokenSpent() {
        return jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM login_tokens WHERE used_at IS NOT NULL", Long.class) > 0;
    }

    /** The value of the session cookie a response sets, or {@code null} when it sets none. */
    protected static String sessionCookieOf(MvcResult result) {
        for (String header : result.getResponse().getHeaders("Set-Cookie")) {
            if (header.startsWith(COOKIE_NAME + "=")) {
                String value = header.substring(COOKIE_NAME.length() + 1, header.indexOf(';'));
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    protected static Cookie cookie(String value) {
        return new Cookie(COOKIE_NAME, value);
    }

    /** Asks for a link as {@code email}, follows it, and returns the session cookie. */
    protected String signIn(String email) throws Exception {
        askForLink(email);
        String value = sessionCookieOf(verify(lastToken()));
        assertThat(value).as("signing in sets a cookie").isNotNull();
        return value;
    }
}
