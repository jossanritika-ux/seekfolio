package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import design.seekfolio.ingest.adapters.StubHttp;
import design.seekfolio.security.LogCapture;
import design.seekfolio.shared.CrawlRequests;
import design.seekfolio.shared.CrawlRequests.Demand;
import design.seekfolio.shared.EmergencyFetch;
import design.seekfolio.shared.EmergencyFetch.FetchPlan;
import design.seekfolio.shared.EmergencyFetch.Place;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The crawl-worker over a real PostgreSQL and the real fetcher and adapters. Only the polite client is
 * replaced (by a recording fake), so nothing leaves the machine. The timer is parked a day away and the test
 * calls {@code runNext} itself.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "seekfolio.mode=crawl-worker",
        "seekfolio.crawl.emergency.poll-initial-delay=P1D",
        "seekfolio.crawl.emergency.poll-interval=P1D",
        "seekfolio.crawl.emergency.per-hour-boards=4",
        "seekfolio.crawl.emergency.max-boards=3"})
@Import(CrawlRequestWorkerIT.FakeConfig.class)
class CrawlRequestWorkerIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String ACME = "https://boards-api.greenhouse.io/v1/boards/acme/jobs";
    private static final String BETA = "https://boards-api.greenhouse.io/v1/boards/beta/jobs";
    private static final String GAMMA = "https://boards-api.greenhouse.io/v1/boards/gamma/jobs";
    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    private static final Demand DESIGNER = new Demand(Set.of("Product Designer"), List.of(new Place("US", null, null)));

    @Autowired
    private CrawlRequestWorker worker;

    @Autowired
    private CrawlRequests requests;

    @Autowired
    private BoardLocks locks;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SwitchableHttp http;

    @Autowired
    private Switchable fetch;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        RegistryTestDatabase.await(POSTGRES);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        String[] tokens = {"acme", "beta", "gamma"};
        for (int i = 0; i < tokens.length; i++) {
            registry.add("seekfolio.ingest.boards[" + i + "].provider", () -> "greenhouse");
            String token = tokens[i];
            registry.add("seekfolio.ingest.boards[" + i + "].token", () -> token);
            registry.add("seekfolio.ingest.boards[" + i + "].company", () -> token.toUpperCase());
        }
    }

    private UUID ann;
    private UUID bob;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM job");
        jdbc.update("DELETE FROM users");
        jdbc.update("UPDATE board SET status = 'ACTIVE', tier = 'WARM', consecutive_failures = 0, "
                + "last_crawled_at = NULL, last_success_at = NULL, open_jobs = 20, "
                + "countries = '{US}', families = '{design}'");
        http.delegate = StubHttp.empty();
        fetch.failWith = null;
        fetch.beforeRun = null;
        ann = user("ann@example.com");
        bob = user("bob@example.com");
    }

    private UUID user(String email) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email) VALUES (?, ?)", id, email);
        return id;
    }

    private static String list(String... ids) {
        StringBuilder sb = new StringBuilder("{\"jobs\":[");
        for (int i = 0; i < ids.length; i++) {
            sb.append(i > 0 ? "," : "").append("{\"id\":\"").append(ids[i]).append("\",\"title\":\"Product Designer\"")
                    .append(",\"updated_at\":\"2026-12-01T00:00:00Z\",\"first_published\":\"2026-12-01T00:00:00Z\"}");
        }
        return sb.append("]}").toString();
    }

    private static String detail(String board, String id) {
        return "{\"id\":\"" + id + "\",\"title\":\"Product Designer\","
                + "\"absolute_url\":\"https://boards.greenhouse.io/" + board + "/jobs/" + id + "\","
                + "\"location\":{\"name\":\"Remote\"},\"content\":\"<p>Design things.</p>\","
                + "\"first_published\":\"2026-12-01T00:00:00Z\",\"updated_at\":\"2026-12-01T00:00:00Z\"}";
    }

    private static StubHttp board(StubHttp stub, String url, String board, String... ids) {
        stub.serve(url, list(ids));
        for (String id : ids) {
            stub.serve(url + "/" + id + "?pay_transparency=true", detail(board, id));
        }
        return stub;
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private String state(UUID user) {
        return jdbc.queryForObject("SELECT status FROM crawl_request WHERE user_id = ? ORDER BY created_at DESC LIMIT 1",
                String.class, user);
    }

    @Test
    void aQueuedRequestRunsToDoneAndEveryBoardIsRecordedAndAFailingBoardDoesNotFailIt() {
        http.delegate = board(board(StubHttp.empty().fail(BETA, 503), ACME, "acme", "1", "2"), GAMMA, "gamma", "9");
        requests.enqueue(ann, DESIGNER);

        assertThat(worker.runNext()).isTrue();

        assertThat(state(ann)).isEqualTo("DONE");
        assertThat(count("SELECT boards_planned FROM crawl_request")).isEqualTo(3);
        assertThat(count("SELECT boards_done FROM crawl_request")).isEqualTo(3);
        assertThat(count("SELECT jobs_added FROM crawl_request")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM crawl_request_board WHERE ok AND NOT skipped")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM crawl_request_board WHERE NOT ok AND NOT skipped AND board_id = 'greenhouse:beta'"))
                .as("the failed board has its own row").isEqualTo(1);
        assertThat(count("SELECT count(*) FROM job")).isEqualTo(3);
        assertThat(requests.progressOf(ann).orElseThrow().boards()).extracting(CrawlRequests.BoardProgress::company)
                .containsExactlyInAnyOrder("ACME", "GAMMA");
        assertThat(worker.runNext()).as("nothing more waits").isFalse();
    }

    @Test
    void aSkippedBoardIsToldApartFromAFailureAndDoesNotCountToTheHourlyBudget() {
        http.delegate = board(board(StubHttp.empty(), ACME, "acme", "1"), GAMMA, "gamma", "9");
        jdbc.update("UPDATE board SET status = 'PAUSED' WHERE token = 'beta'");
        requests.enqueue(ann, DESIGNER);
        // Another fetch takes acme after the plan was made and before it is read.
        BoardLocks.Held[] held = new BoardLocks.Held[1];
        fetch.beforeRun = () -> held[0] = locks.tryLock("greenhouse:acme").orElseThrow();
        try {
            worker.runNext();
        } finally {
            held[0].close();
        }

        assertThat(state(ann)).isEqualTo("DONE");
        assertThat(count("SELECT count(*) FROM crawl_request_board WHERE skipped AND NOT ok AND board_id = 'greenhouse:acme'"))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM crawl_request_board WHERE NOT skipped")).isEqualTo(1);
        assertThat(queueFetchedSince()).as("only the fetched board counts to the budget").isEqualTo(1);
    }

    private int queueFetchedSince() {
        return count("SELECT count(*) FROM crawl_request_board WHERE NOT skipped AND finished_at > ?",
                java.sql.Timestamp.from(NOW.minusSeconds(3600)));
    }

    @Test
    void whenTheHourlyBudgetIsUsedUpTheRequestWaitsAndRunsOnceTheHourHasPassed() {
        http.delegate = board(board(board(StubHttp.empty(), ACME, "acme", "1"), BETA, "beta", "2"), GAMMA, "gamma", "3");
        UUID earlier = UUID.randomUUID();
        jdbc.update("INSERT INTO crawl_request (id, user_id, titles, places, fingerprint, status, created_at, finished_at) "
                + "VALUES (?, ?, '[]', '[]', 'old', 'DONE', ?, ?)", earlier, bob, java.sql.Timestamp.from(NOW),
                java.sql.Timestamp.from(NOW));
        for (String board : List.of("a", "b", "c", "d")) {
            jdbc.update("INSERT INTO crawl_request_board (request_id, board_id, company, ok, skipped, finished_at) "
                    + "VALUES (?, ?, 'X', true, false, ?)", earlier, "greenhouse:" + board, java.sql.Timestamp.from(NOW.minusSeconds(60)));
        }
        requests.enqueue(ann, DESIGNER);

        assertThat(worker.runNext()).as("4 boards fetched this hour, the budget is 4").isFalse();
        assertThat(state(ann)).isEqualTo("QUEUED");
        assertThat(http.delegate.requests()).isEmpty();

        jdbc.update("UPDATE crawl_request_board SET finished_at = ? WHERE request_id = ?",
                java.sql.Timestamp.from(NOW.minusSeconds(3601)), earlier);
        assertThat(worker.runNext()).isTrue();
        assertThat(state(ann)).isEqualTo("DONE");
    }

    @Test
    void theBudgetThatIsLeftLimitsHowManyBoardsAreFetched() {
        http.delegate = board(board(board(StubHttp.empty(), ACME, "acme", "1"), BETA, "beta", "2"), GAMMA, "gamma", "3");
        UUID earlier = UUID.randomUUID();
        jdbc.update("INSERT INTO crawl_request (id, user_id, titles, places, fingerprint, status, created_at, finished_at) "
                + "VALUES (?, ?, '[]', '[]', 'old', 'DONE', ?, ?)", earlier, bob, java.sql.Timestamp.from(NOW),
                java.sql.Timestamp.from(NOW));
        for (String board : List.of("a", "b", "c")) {
            jdbc.update("INSERT INTO crawl_request_board (request_id, board_id, company, ok, skipped, finished_at) "
                    + "VALUES (?, ?, 'X', true, false, ?)", earlier, "greenhouse:" + board, java.sql.Timestamp.from(NOW.minusSeconds(60)));
        }
        requests.enqueue(ann, DESIGNER);

        worker.runNext();

        assertThat(count("SELECT boards_planned FROM crawl_request WHERE user_id = ?", ann)).as("4 - 3 left").isEqualTo(1);
        assertThat(http.delegate.requests().stream().filter(u -> u.endsWith("/jobs")).count()).isEqualTo(1);
    }

    @Test
    void aFaultOfTheFetchItselfFailsTheRequestAndFreesTheUsersSlot() {
        fetch.failWith = new IllegalStateException("Zanzibar Wrangler exploded");
        requests.enqueue(ann, DESIGNER);

        try (LogCapture logs = new LogCapture("design.seekfolio")) {
            assertThat(worker.runNext()).isTrue();

            assertThat(logs.text()).contains("crawl request failed").doesNotContain("Zanzibar");
        }

        assertThat(state(ann)).isEqualTo("FAILED");
        assertThat(count("SELECT count(*) FROM crawl_request WHERE finished_at IS NOT NULL")).isEqualTo(1);
    }

    @Test
    void requestsRunOneAtATimeOldestFirst() {
        http.delegate = board(StubHttp.empty(), ACME, "acme", "1");
        requests.enqueue(ann, DESIGNER);
        jdbc.update("UPDATE crawl_request SET created_at = created_at - interval '1 minute'");
        requests.enqueue(bob, DESIGNER);

        assertThat(worker.runNext()).isTrue();

        assertThat(state(ann)).isEqualTo("DONE");
        assertThat(state(bob)).isEqualTo("QUEUED");
    }

    @Test
    void aRequestLeftRunningByADeadWorkerIsFailedOnceItIsOlderThanTheLimit() {
        requests.enqueue(ann, DESIGNER);
        jdbc.update("UPDATE crawl_request SET status = 'RUNNING', started_at = ?", java.sql.Timestamp.from(NOW.minusSeconds(3601)));
        requests.enqueue(bob, DESIGNER);
        jdbc.update("UPDATE crawl_request SET status = 'RUNNING', started_at = ? WHERE user_id = ?",
                java.sql.Timestamp.from(NOW.minusSeconds(60)), bob);

        worker.runNext();

        assertThat(state(ann)).isEqualTo("FAILED");
        assertThat(state(bob)).as("a recent running request is left alone").isEqualTo("RUNNING");
    }

    @Test
    void theLogHoldsCountsOnly() {
        http.delegate = board(StubHttp.empty(), ACME, "acme", "1");
        requests.enqueue(ann, new Demand(Set.of("Product Designer"), List.of(new Place("US", "Qwertyland", "Xylophone City"))));

        try (LogCapture logs = new LogCapture("design.seekfolio")) {
            worker.runNext();

            assertThat(logs.text()).contains("crawl request done").doesNotContain("Product Designer")
                    .doesNotContain("Qwertyland").doesNotContain("Xylophone").doesNotContain("Design things");
        }
    }

    @TestConfiguration
    static class FakeConfig {
        @Bean
        @Primary
        SwitchableHttp politeHttpClient() {
            return new SwitchableHttp();
        }

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        /** The real fetcher, unless a test makes it throw. */
        @Bean
        @Primary
        Switchable switchableFetch(EmergencyFetcher real) {
            return new Switchable(real);
        }
    }

    static final class Switchable implements EmergencyFetch {
        private final EmergencyFetch real;
        volatile RuntimeException failWith;
        volatile Runnable beforeRun;

        Switchable(EmergencyFetch real) {
            this.real = real;
        }

        @Override
        public FetchPlan plan(Set<String> titles, List<Place> places, int maxBoards) {
            if (failWith != null) {
                throw failWith;
            }
            return real.plan(titles, places, maxBoards);
        }

        @Override
        public void run(FetchPlan plan, Consumer<BoardOutcome> progress) {
            if (beforeRun != null) {
                beforeRun.run();
            }
            real.run(plan, progress);
        }
    }

    static final class SwitchableHttp implements PoliteHttpClient {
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
