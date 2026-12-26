package design.seekfolio.security;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import design.seekfolio.contacts.HunterController;
import design.seekfolio.ingest.CrawlService;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.adapters.StubHttp;
import design.seekfolio.jobs.ApiProperties;
import design.seekfolio.jobs.CrawlStatusRepository;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobApiController;
import design.seekfolio.jobs.JobPersistenceException;
import design.seekfolio.jobs.JobRepository;
import design.seekfolio.jobs.JdbcCrawlStatusRepository;
import design.seekfolio.jobs.JdbcJobRepository;
import design.seekfolio.jobs.PostedPrecision;
import design.seekfolio.shared.ApiErrorAdvice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * A full real crawl (the real adapters, normalizer, repositories and a real PostgreSQL migrated by
 * Flyway; only outbound HTTP is a stub) with unmistakable canary strings in everything that must
 * stay out of a log: the posting's title, location and description, the database password, the
 * Hunter key and a Hunter contact. The loggers of the application and of the data path are raised
 * to DEBUG, and every message and every exception, with its cause chain, is searched.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "seekfolio.contacts.enabled=true",
        "seekfolio.contacts.hunter-api-key=" + LogHygieneIT.HUNTER_KEY
})
@Import(LogHygieneIT.StubHttpConfig.class)
class LogHygieneIT {

    static final String HUNTER_KEY = "CANARY-HUNTERKEY-0b7d";
    private static final String DB_PASSWORD = "CANARY-DBPW-3c1e";
    private static final String TITLE = "Product Designer CANARY-TITLE-91bc";
    private static final String LOCATION = "CANARY-LOC-55d0, Remote";
    private static final String DESCRIPTION = "CANARY-DESC-7f3a: the full description text of this role, long enough "
            + "that logging it would be a leak and not a coincidence.";
    private static final String CONTACT = "canary-contact-8e21@figma.com";
    private static final String LEAKY_FAILURE = "boom CANARY-LEAK-d4a2 https://api.lever.co/v0/postings/beta"
            + "?api_key=CANARY-LEAK-key body={\"description\":\"" + "CANARY-DESC-7f3a\"}";

    private static final List<String> CANARIES = List.of(
            "CANARY-TITLE", "CANARY-LOC", "CANARY-DESC", "CANARY-DBPW", "CANARY-HUNTERKEY", "CANARY-LEAK",
            "canary-contact", "api_key");

    private static final String GREENHOUSE_LIST = "https://boards-api.greenhouse.io/v1/boards/acme/jobs";
    private static final String LEVER_LIST = "https://api.lever.co/v0/postings/beta?mode=json";
    private static final String HUNTER_SEARCH = "https://api.hunter.io/v2/domain-search?domain=figma.com"
            + "&department=design%2Chr&verification_status=valid&limit=10&api_key=" + HUNTER_KEY;
    private static final String[] LOGGERS = {"design.seekfolio", "org.springframework", "com.zaxxer.hikari",
            "org.flywaydb", "org.postgresql"};

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withPassword(DB_PASSWORD);

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @Autowired
    private CrawlService crawlService;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private CrawlStatusRepository crawlStatusRepository;

    @Autowired
    private HunterController hunter;

    @Autowired
    private PoliteHttpClient politeHttpClient;

    private DelegatingHttp http;

    private static void awaitConnectable() {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        while (true) {
            try (java.sql.Connection ignored = java.sql.DriverManager.getConnection(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
                return;
            } catch (java.sql.SQLException e) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("postgres never became connectable", e);
                }
                try {
                    Thread.sleep(250);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ie);
                }
            }
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        awaitConnectable();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("seekfolio.ingest.boards[0].provider", () -> "greenhouse");
        registry.add("seekfolio.ingest.boards[0].token", () -> "acme");
        registry.add("seekfolio.ingest.boards[0].company", () -> "Acme");
        registry.add("seekfolio.ingest.boards[1].provider", () -> "lever");
        registry.add("seekfolio.ingest.boards[1].token", () -> "beta");
        registry.add("seekfolio.ingest.boards[1].company", () -> "BetaCo");
    }

    @BeforeEach
    void clean() {
        jdbc.getJdbcTemplate().update("DELETE FROM job");
        jdbc.getJdbcTemplate().update("DELETE FROM crawl_status");
        jdbc.getJdbcTemplate().update("DELETE FROM crawl_board_success");
        // Each test starts with every board ACTIVE and never crawled, so it is due.
        jdbc.getJdbcTemplate().update(
                "UPDATE board SET status = 'ACTIVE', consecutive_failures = 0, last_crawled_at = NULL");
        http = (DelegatingHttp) politeHttpClient;
    }

    private static String greenhouseList(String id) {
        return "{\"jobs\":[{\"id\":" + id + ",\"title\":\"" + TITLE + "\",\"updated_at\":\"2026-11-01T00:00:00Z\","
                + "\"first_published\":\"2026-11-01T00:00:00Z\"}]}";
    }

    private static String greenhouseDetail(String id) {
        return "{\"id\":" + id + ",\"title\":\"" + TITLE + "\","
                + "\"absolute_url\":\"https://boards.greenhouse.io/acme/jobs/" + id + "\","
                + "\"location\":{\"name\":\"" + LOCATION + "\"},\"content\":\"<p>" + DESCRIPTION + "</p>\","
                + "\"first_published\":\"2026-11-01T00:00:00Z\",\"updated_at\":\"2026-11-01T00:00:00Z\"}";
    }

    private static String detailUrl(String id) {
        return GREENHOUSE_LIST + "/" + id + "?pay_transparency=true";
    }

    private static void assertNoCanaryIn(String text) {
        for (String canary : CANARIES) {
            assertThat(text).as("log text must not contain '%s'", canary).doesNotContain(canary);
        }
    }

    private static String chain(Throwable t) {
        StringBuilder out = new StringBuilder();
        for (Throwable c = t; c != null && out.length() < 100_000; c = c.getCause()) {
            out.append(c.getClass().getName()).append(": ").append(c.getMessage()).append('\n');
        }
        return out.toString();
    }

    @Test
    void crawlLogsDoNotContainFullDescriptionText() throws Exception {
        http.delegate = StubHttp.empty()
                .serve(GREENHOUSE_LIST, greenhouseList("\"1\""))
                .serve(detailUrl("1"), greenhouseDetail("1"))
                .serve(LEVER_LIST, "[]");

        try (LogCapture logs = new LogCapture(LOGGERS)) {
            crawlService.crawlAll();

            JobApiController api = new JobApiController(jobRepository, crawlStatusRepository,
                    new ApiProperties(null, false, null, null, null, null), Clock.systemUTC());
            String served = new String(api.list(new org.springframework.mock.web.MockHttpServletRequest(), null).getBody());
            String id = jobRepository.findAllOpen().get(0).id();
            String text = new String(api.text(id, new org.springframework.mock.web.MockHttpServletRequest(), null).getBody());
            assertThat(served).as("the posting was really crawled, stored and served")
                    .contains("CANARY-TITLE-91bc", "CANARY-LOC-55d0");
            assertThat(text).as("and its text is served on request").contains("CANARY-DESC-7f3a");
            assertThat(logs.text()).as("the capture is live").contains("crawled greenhouse:acme");
            assertNoCanaryIn(logs.text());
        }
    }

    @Test
    void aFailedBoardAndAClientThatLeaksContentInItsMessageStayOutOfTheLogs() {
        http.delegate = StubHttp.empty()
                .serve(GREENHOUSE_LIST, greenhouseList("\"1\""))
                .crash(detailUrl("1"), new IllegalStateException(LEAKY_FAILURE))
                .crash(LEVER_LIST, new IllegalStateException(LEAKY_FAILURE));

        try (LogCapture logs = new LogCapture(LOGGERS)) {
            var result = crawlService.crawlAll();

            assertThat(result.failedSources()).contains("lever:beta");
            assertThat(logs.text()).as("the capture is live").contains("lever:beta");
            assertNoCanaryIn(logs.text());
        }
    }

    @Test
    void databaseCredentialsNeverAppearInLogsOrErrorResponses() throws Exception {
        http.delegate = StubHttp.empty()
                .serve(GREENHOUSE_LIST, greenhouseList("\"1\""))
                .serve(detailUrl("1"), greenhouseDetail("1"))
                .serve(LEVER_LIST, "[]");

        try (LogCapture logs = new LogCapture(LOGGERS)) {
            crawlService.crawlAll();

            // 1. A store failure that PostgreSQL describes with the whole failing row (a CHECK
            // violation prints "Failing row contains (...)", description included).
            Instant at = Instant.parse("2026-12-19T22:14:03Z");
            Job poisoned = Job.of("gh-acme-9", "greenhouse:acme", "9", "Acme", TITLE, LOCATION, "remote", false,
                    "zz", at, PostedPrecision.TIMESTAMP, "https://example.com/9", DESCRIPTION, null, at, at, at, null);
            assertThatThrownBy(() -> jobRepository.upsertAll(List.of(poisoned)))
                    .isInstanceOf(JobPersistenceException.class)
                    .satisfies(e -> assertNoCanaryIn(chain(e)))
                    .satisfies(e -> assertThat(e.getCause()).as("the driver's exception is not chained").isNull());

            // 2. The same store unreachable, with the real password in the connection settings: the
            // answer to a caller is the fixed body, whatever the driver said.
            var unreachable = new NamedParameterJdbcTemplate(new DriverManagerDataSource(
                    "jdbc:postgresql://localhost:1/seekfolio?connectTimeout=1", POSTGRES.getUsername(), DB_PASSWORD));
            Clock clock = Clock.fixed(at, ZoneOffset.UTC);
            JobApiController broken = new JobApiController(new JdbcJobRepository(unreachable, clock),
                    new JdbcCrawlStatusRepository(unreachable), new ApiProperties(null, false, null, null, null, null), clock);
            MockMvc mvc = MockMvcBuilders.standaloneSetup(broken).setControllerAdvice(new ApiErrorAdvice()).build();
            MockHttpServletResponse response = mvc.perform(get("/api/jobs")).andReturn().getResponse();

            assertThat(response.getStatus()).isEqualTo(500);
            assertThat(response.getContentAsString()).isEqualTo("{\"error\":\"internal_error\"}");
            assertNoCanaryIn(response.getContentAsString());

            assertThat(logs.text()).as("the capture is live").contains("crawled greenhouse:acme", "request failed");
            assertNoCanaryIn(logs.text());
        }
    }

    @Test
    void hunterResponsesAreNeverLogged() throws Exception {
        http.delegate = StubHttp.empty().serve(HUNTER_SEARCH, "{\"data\":{\"emails\":[{\"value\":\"" + CONTACT + "\","
                + "\"type\":\"personal\",\"first_name\":\"Canary\",\"last_name\":\"Personname\","
                + "\"position\":\"Head of Design\",\"verification\":{\"status\":\"valid\"}}]}}");
        MockMvc mvc = MockMvcBuilders.standaloneSetup(hunter).build();

        try (LogCapture logs = new LogCapture(LOGGERS)) {
            String answer = mvc.perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                    .andReturn().getResponse().getContentAsString();

            assertThat(answer).as("the caller does get the contact, and not the key")
                    .contains(CONTACT).doesNotContain(HUNTER_KEY);
            assertThat(http.delegate.requests()).as("the lookup really went out").containsExactly(HUNTER_SEARCH);
            assertThat(logs.text()).doesNotContain(CONTACT, "Personname", "Head of Design");
            assertNoCanaryIn(logs.text());
        }
    }

    // ---- fakes ---------------------------------------------------------------------------------

    @TestConfiguration
    static class StubHttpConfig {
        @Bean
        @Primary
        PoliteHttpClient politeHttpClient() {
            return new DelegatingHttp();
        }
    }

    static final class DelegatingHttp implements PoliteHttpClient {
        volatile StubHttp delegate = StubHttp.empty();

        @Override
        public Reply get(String url, ResponseKind kind) {
            return delegate.get(url, kind);
        }

        @Override
        public Reply post(String url, String jsonBody, ResponseKind kind) {
            return delegate.post(url, jsonBody, kind);
        }
    }
}
