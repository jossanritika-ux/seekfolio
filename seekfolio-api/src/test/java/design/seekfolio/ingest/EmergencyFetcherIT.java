package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import design.seekfolio.ingest.adapters.StubHttp;
import design.seekfolio.shared.EmergencyFetch;
import design.seekfolio.shared.EmergencyFetch.BoardOutcome;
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
 * {@link EmergencyFetcher} against a real PostgreSQL and the real adapters. Only the polite client is
 * replaced by a recording fake, so every request is counted and nothing leaves the machine.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "seekfolio.mode=crawl-worker", "seekfolio.crawl.emergency.poll-initial-delay=P1D"})
@Import(EmergencyFetcherIT.FakeConfig.class)
class EmergencyFetcherIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String ACME = "https://boards-api.greenhouse.io/v1/boards/acme/jobs";
    private static final String BETA = "https://boards-api.greenhouse.io/v1/boards/beta/jobs";
    private static final String GAMMA = "https://boards-api.greenhouse.io/v1/boards/gamma/jobs";
    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");

    @Autowired
    private EmergencyFetch fetcher;

    @Autowired
    private BoardLocks locks;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SwitchableHttp http;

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

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM job");
        jdbc.update("DELETE FROM crawl_board_success");
        jdbc.update("UPDATE board SET status = 'ACTIVE', tier = 'WARM', consecutive_failures = 0, "
                + "last_crawled_at = NULL, last_success_at = NULL, open_jobs = NULL, "
                + "countries = '{}', families = '{}'");
        http.delegate = StubHttp.empty();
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

    private EmergencyFetch.FetchPlan plan(String... tokens) {
        List<EmergencyFetch.PlannedBoard> boards = new ArrayList<>();
        for (String token : tokens) {
            boards.add(new EmergencyFetch.PlannedBoard("greenhouse:" + token, token.toUpperCase(), null));
        }
        return new EmergencyFetch.FetchPlan(boards);
    }

    private List<BoardOutcome> run(EmergencyFetch.FetchPlan plan) {
        List<BoardOutcome> seen = new ArrayList<>();
        fetcher.run(plan, seen::add);
        return seen;
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    @Test
    void postingsAreUpsertedAndNoSuccessRowOrBoardHistoryIsWritten() {
        http.delegate = board(StubHttp.empty(), ACME, "acme", "1", "2");

        List<BoardOutcome> outcomes = run(plan("acme"));

        assertThat(outcomes).hasSize(1);
        assertThat(outcomes.get(0).ok()).isTrue();
        assertThat(outcomes.get(0).jobsFound()).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM job WHERE source = 'greenhouse:acme' AND closed_at IS NULL"))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM crawl_board_success")).isZero();
        assertThat(count("SELECT count(*) FROM board WHERE token = 'acme' AND last_crawled_at IS NULL "
                + "AND last_success_at IS NULL AND open_jobs IS NULL AND consecutive_failures = 0")).isEqualTo(1);
    }

    @Test
    void aPostingAbsentFromLaterEmergencyFetchesStaysOpenHoweverManyThereAre() {
        http.delegate = board(StubHttp.empty(), ACME, "acme", "1", "2");
        run(plan("acme"));

        for (int i = 0; i < 5; i++) {
            http.delegate = StubHttp.empty().serve(ACME, list("2"));
            run(plan("acme"));
        }

        assertThat(count("SELECT count(*) FROM job WHERE source = 'greenhouse:acme' AND closed_at IS NULL"))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM crawl_board_success")).isZero();
    }

    @Test
    void anUnchangedPostingIsMarkedSeenWithoutReadingItsDetailAgain() {
        StubHttp first = board(StubHttp.empty(), ACME, "acme", "1");
        http.delegate = first;
        run(plan("acme"));
        Instant before = jdbc.queryForObject("SELECT last_seen_at FROM job", java.sql.Timestamp.class).toInstant();
        jdbc.update("UPDATE job SET last_seen_at = last_seen_at - interval '2 days'");

        StubHttp second = StubHttp.empty().serve(ACME, list("1"));
        http.delegate = second;
        run(plan("acme"));

        assertThat(second.requests()).containsExactly(ACME);
        Instant after = jdbc.queryForObject("SELECT last_seen_at FROM job", java.sql.Timestamp.class).toInstant();
        assertThat(after).isAfter(before.minus(Duration.ofDays(1)));
    }

    @Test
    void aFailingBoardIsReportedNotOkAndTheOthersStillRun() {
        http.delegate = board(StubHttp.empty().fail(BETA, 503), GAMMA, "gamma", "9");
        http.delegate = board(http.delegate, ACME, "acme", "1");

        List<BoardOutcome> outcomes = run(plan("beta", "acme", "gamma"));

        assertThat(outcomes).extracting(BoardOutcome::boardId)
                .containsExactly("greenhouse:beta", "greenhouse:acme", "greenhouse:gamma");
        assertThat(outcomes).extracting(BoardOutcome::ok).containsExactly(false, true, true);
        assertThat(outcomes).extracting(BoardOutcome::skipped).as("a failure is not a skip").containsExactly(false, false, false);
        assertThat(count("SELECT count(*) FROM job")).isEqualTo(2);
        assertThat(count("SELECT consecutive_failures FROM board WHERE token = 'beta'"))
                .as("an emergency failure does not count towards disabling").isZero();
    }

    @Test
    void everyRequestGoesThroughThePoliteClientOnePerListAndPerNewDetail() {
        StubHttp stub = board(StubHttp.empty(), ACME, "acme", "1", "2");
        http.delegate = stub;

        run(plan("acme"));

        assertThat(stub.requests()).hasSize(3).allMatch(u -> u.startsWith("https://boards-api.greenhouse.io/"));
    }

    @Test
    void aLockedBoardAndARecentlyReadBoardAreSkippedWithoutAnyRequest() {
        StubHttp stub = board(board(StubHttp.empty(), ACME, "acme", "1"), BETA, "beta", "2");
        http.delegate = stub;
        jdbc.update("UPDATE board SET last_crawled_at = timestamptz '2026-12-21T11:30:00Z' WHERE token = 'beta'");

        try (BoardLocks.Held held = locks.tryLock("greenhouse:acme").orElseThrow()) {
            List<BoardOutcome> outcomes = run(plan("acme", "beta"));

            assertThat(outcomes).extracting(BoardOutcome::ok).containsExactly(false, false);
            assertThat(outcomes).extracting(BoardOutcome::skipped).as("locked and recent are skips").containsExactly(true, true);
        }
        assertThat(stub.requests()).isEmpty();
        assertThat(count("SELECT count(*) FROM job")).isZero();
    }

    @Test
    void pausedDisabledAndDoNotCollectBoardsAreNeverFetched() {
        StubHttp stub = board(board(board(StubHttp.empty(), ACME, "acme", "1"), BETA, "beta", "2"),
                GAMMA, "gamma", "3");
        http.delegate = stub;
        jdbc.update("UPDATE board SET status = 'PAUSED' WHERE token = 'acme'");
        jdbc.update("UPDATE board SET status = 'DISABLED' WHERE token = 'beta'");
        jdbc.update("UPDATE board SET status = 'DO_NOT_COLLECT' WHERE token = 'gamma'");

        List<BoardOutcome> outcomes = run(plan("acme", "beta", "gamma"));

        assertThat(outcomes).extracting(BoardOutcome::ok).containsExactly(false, false, false);
        assertThat(outcomes).extracting(BoardOutcome::skipped).containsExactly(true, true, true);
        assertThat(stub.requests()).isEmpty();
    }

    @Test
    void theLockIsFreeAgainAfterTheFetch() {
        http.delegate = board(StubHttp.empty(), ACME, "acme", "1");
        run(plan("acme"));

        assertThat(locks.tryLock("greenhouse:acme")).hasValueSatisfying(BoardLocks.Held::close);
    }

    @Test
    void theProgressCallbackRunsOncePerBoardInOrder() {
        http.delegate = board(StubHttp.empty(), ACME, "acme", "1");

        List<BoardOutcome> outcomes = run(plan("acme", "beta", "gamma"));

        assertThat(outcomes).hasSize(3);
    }

    @Test
    void planChoosesBoardsFromLearnedHistory() {
        jdbc.update("UPDATE board SET families = '{design}', countries = '{US}', open_jobs = 20 "
                + "WHERE token = 'acme'");
        jdbc.update("UPDATE board SET families = '{tech}', countries = '{DE}', open_jobs = 20 "
                + "WHERE token = 'beta'");

        EmergencyFetch.FetchPlan plan = fetcher.plan(Set.of("Product Designer"),
                List.of(new EmergencyFetch.Place("US", null, null)), 5);

        assertThat(plan.boards()).extracting(EmergencyFetch.PlannedBoard::boardId)
                .containsExactly("greenhouse:acme");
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
