package design.seekfolio;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.ingest.CrawlService;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.adapters.StubHttp;
import design.seekfolio.jobs.ApiProperties;
import design.seekfolio.jobs.CrawlStatusRepository;
import design.seekfolio.jobs.JobApiController;
import design.seekfolio.jobs.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real crawl-to-API path, end to end: {@link CrawlService} reading two configured boards
 * through a faked {@link PoliteHttpClient}, storing through the real {@link JobRepository} against
 * a real PostgreSQL migrated by the real Flyway scripts, and {@link JobApiController} serving what
 * was stored. Only outbound HTTP is faked; everything else comes from the real Spring context.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(CrawlToApiIT.HttpFakeConfig.class)
class CrawlToApiIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String GREENHOUSE_LIST = "https://boards-api.greenhouse.io/v1/boards/acme/jobs";
    private static final String LEVER_LIST = "https://api.lever.co/v0/postings/beta?mode=json";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @Autowired
    private CrawlService crawlService;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private CrawlStatusRepository crawlStatusRepository;

    @Autowired
    private PoliteHttpClient politeHttpClient;

    @Autowired
    private MutableClock clock;

    private DelegatingHttp http;

    /** Some container runtimes publish the mapped port a moment after the container reports ready. */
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
    static void datasource(DynamicPropertyRegistry registry) {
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
        http.delegate = StubHttp.empty();
        clock.set(Instant.parse("2026-12-01T10:00:00Z"));
    }

    private JobApiController apiController() {
        return new JobApiController(jobRepository, crawlStatusRepository,
                new ApiProperties(null, false, null, null, null, null), clock);
    }

    private JsonNode fetch() throws Exception {
        JobApiController controller = apiController();
        var response = controller.list(new MockHttpServletRequest(), null);
        return JSON.readTree(response.getBody());
    }

    private static JsonNode byId(JsonNode jobs, String id) {
        for (JsonNode job : jobs) {
            if (job.get("id").asText().equals(id)) {
                return job;
            }
        }
        return null;
    }

    // ---- fixtures --------------------------------------------------------------------------------

    private static String greenhouseList(String... idsAndUpdated) {
        // idsAndUpdated is pairs of id, updatedAt
        StringBuilder sb = new StringBuilder("{\"jobs\":[");
        for (int i = 0; i < idsAndUpdated.length; i += 2) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"id\":").append(idsAndUpdated[i])
                    .append(",\"title\":\"Product Designer\"")
                    .append(",\"updated_at\":\"").append(idsAndUpdated[i + 1]).append("\"")
                    .append(",\"first_published\":\"").append(idsAndUpdated[i + 1]).append("\"}");
        }
        sb.append("]}");
        return sb.toString();
    }

    private static String greenhouseDetail(String id) {
        return "{\"id\":" + id + ",\"title\":\"Product Designer\","
                + "\"absolute_url\":\"https://boards.greenhouse.io/acme/jobs/" + id + "\","
                + "\"location\":{\"name\":\"Remote\"},\"content\":\"<p>Design things.</p>\","
                + "\"first_published\":\"2026-11-01T00:00:00Z\",\"updated_at\":\"2026-11-01T00:00:00Z\"}";
    }

    private static final String LEVER_EMPTY = "[]";

    private StubHttp greenhouseAndLever(String listBody, String... detailUrlsAndBodies) {
        StubHttp stub = StubHttp.empty().serve(GREENHOUSE_LIST, listBody).serve(LEVER_LIST, LEVER_EMPTY);
        for (int i = 0; i < detailUrlsAndBodies.length; i += 2) {
            stub.serve(detailUrlsAndBodies[i], detailUrlsAndBodies[i + 1]);
        }
        return stub;
    }

    private static String detailUrl(String id) {
        return GREENHOUSE_LIST + "/" + id + "?pay_transparency=true";
    }

    // ---- tests -------------------------------------------------------------------------------

    @Test
    void crawlStoresNormalizedJobsAndApiServesThem() throws Exception {
        http.delegate = greenhouseAndLever(
                greenhouseList("\"1\"", "2026-11-01T00:00:00Z", "\"2\"", "2026-11-02T00:00:00Z"),
                detailUrl("1"), greenhouseDetail("1"),
                detailUrl("2"), greenhouseDetail("2"));

        crawlService.crawlAll();

        JsonNode body = fetch();
        JsonNode jobs = body.get("jobs");
        assertThat(jobs).hasSize(2);
        JsonNode job1 = byId(jobs, "gh-acme-1");
        assertThat(job1).isNotNull();
        assertThat(job1.get("company").asText()).isEqualTo("Acme");
        assertThat(job1.get("title").asText()).isEqualTo("Product Designer");
        assertThat(byId(jobs, "gh-acme-2")).isNotNull();
        assertThat(body.get("failedSources")).isEmpty();
    }

    @Test
    void vanishedPostingDisappearsFromApiAfterThreeCrawls() throws Exception {
        String sameUpdated = "2026-11-02T00:00:00Z";
        http.delegate = greenhouseAndLever(
                greenhouseList("\"1\"", "2026-11-01T00:00:00Z", "\"2\"", sameUpdated),
                detailUrl("1"), greenhouseDetail("1"),
                detailUrl("2"), greenhouseDetail("2"));
        crawlService.crawlAll(); // crawl 1: both listed

        // crawls 2, 3, 4: job "1" no longer listed; job "2" keeps appearing with the same
        // updated_at, so its detail is never re-fetched.
        for (int i = 0; i < 3; i++) {
            clock.advance(java.time.Duration.ofDays(1));
            http.delegate = greenhouseAndLever(greenhouseList("\"2\"", sameUpdated));
            crawlService.crawlAll();
        }

        JsonNode jobs = fetch().get("jobs");
        assertThat(byId(jobs, "gh-acme-1")).as("vanished posting absent from the API").isNull();
        assertThat(byId(jobs, "gh-acme-2")).as("still-listed posting present").isNotNull();
        assertThat(jobRepository.findAllOpen()).extracting(j -> j.id())
                .as("closed, not deleted").doesNotContain("gh-acme-1").contains("gh-acme-2");
    }

    @Test
    void partialSourceFailureSurfacesInFailedSourcesButJobsStillServe() throws Exception {
        http.delegate = StubHttp.empty()
                .serve(GREENHOUSE_LIST, greenhouseList("\"1\"", "2026-11-01T00:00:00Z"))
                .serve(detailUrl("1"), greenhouseDetail("1"))
                .fail(LEVER_LIST, 503);

        crawlService.crawlAll();

        JsonNode body = fetch();
        List<String> failed = new java.util.ArrayList<>();
        body.get("failedSources").forEach(n -> failed.add(n.asText()));
        assertThat(failed).containsExactly("Beta");
        assertThat(byId(body.get("jobs"), "gh-acme-1")).isNotNull();
    }

    // ---- fakes -------------------------------------------------------------------------------

    @TestConfiguration
    static class HttpFakeConfig {
        @Bean
        @Primary
        PoliteHttpClient politeHttpClient() {
            return new DelegatingHttp();
        }

        @Bean
        MutableClock testClock() {
            return new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        }

        @Bean
        @Primary
        Clock primaryClock(MutableClock testClock) {
            return testClock;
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

    /** A clock the test advances by hand, so each crawl gets a distinct, deterministic instant. */
    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant at) {
            now = at;
        }

        void advance(java.time.Duration by) {
            now = now.plus(by);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
