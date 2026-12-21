package design.seekfolio.ingest;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import design.seekfolio.security.LogCapture;
import design.seekfolio.shared.CrawlRequests;
import design.seekfolio.shared.CrawlRequests.Demand;
import design.seekfolio.shared.CrawlRequests.State;
import design.seekfolio.shared.EmergencyFetch.BoardOutcome;
import design.seekfolio.shared.EmergencyFetch.Place;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The request queue over a real PostgreSQL (serve mode, no worker): what is queued and what is dropped, who
 * can read what, and what the cleanup deletes.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CrawlRequestsIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private CrawlRequests requests;

    @Autowired
    private JdbcCrawlRequests queue;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        RegistryTestDatabase.await(POSTGRES);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private UUID ann;
    private UUID bob;

    @BeforeEach
    void twoUsers() {
        jdbc.update("DELETE FROM users");
        ann = user("ann@example.com");
        bob = user("bob@example.com");
    }

    private UUID user(String email) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email) VALUES (?, ?)", id, email);
        return id;
    }

    private static Demand demand(String title) {
        return new Demand(Set.of(title), List.of(new Place("US", null, null)));
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** Ends the user's open request as the worker would, {@code hoursAgo} hours ago. */
    private void finish(UUID user, int hoursAgo) {
        jdbc.update("UPDATE crawl_request SET status = 'DONE', started_at = now() - make_interval(hours => ? + 1), "
                + "finished_at = now() - make_interval(hours => ?) WHERE user_id = ? AND status IN ('QUEUED', 'RUNNING')",
                hoursAgo, hoursAgo, user);
    }

    /** Moves everything the user has queued so far {@code hours} back in time. */
    private void age(UUID user, int hours) {
        jdbc.update("UPDATE crawl_request SET created_at = created_at - make_interval(hours => ?) WHERE user_id = ?",
                hours, user);
    }

    @Test
    void enqueueStoresAQueuedRequestAndStatusOfReadsItBack() {
        Demand demand = demand("Product Designer");

        requests.enqueue(ann, demand);

        assertThat(requests.statusOf(ann)).hasValueSatisfying(status -> {
            assertThat(status.state()).isEqualTo(State.QUEUED);
            assertThat(status.fingerprint()).isEqualTo(demand.fingerprint());
            assertThat(status.finishedAt()).isNull();
        });
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", ann)).isEqualTo(1);
        assertThat(requests.statusOf(bob)).isEmpty();
    }

    @Test
    void theSameDemandIsDroppedWhileTheRequestIsOpenOrFinishedLessThanADayAgo() {
        requests.enqueue(ann, demand("Product Designer"));
        requests.enqueue(ann, demand("product designer"));
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", ann)).as("still queued").isEqualTo(1);

        finish(ann, 23);
        requests.enqueue(ann, demand("Product Designer"));
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", ann)).as("finished 23 h ago").isEqualTo(1);
    }

    @Test
    void theSameDemandIsQueuedAgainADayAfterTheLastOneFinished() {
        requests.enqueue(ann, demand("Product Designer"));
        finish(ann, 25);

        requests.enqueue(ann, demand("Product Designer"));

        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", ann)).isEqualTo(2);
        assertThat(requests.statusOf(ann)).hasValueSatisfying(s -> assertThat(s.state()).isEqualTo(State.QUEUED));
    }

    @Test
    void aFailedRequestAlsoBlocksTheSameDemandForADay() {
        requests.enqueue(ann, demand("Product Designer"));
        finish(ann, 1);
        jdbc.update("UPDATE crawl_request SET status = 'FAILED' WHERE user_id = ?", ann);

        requests.enqueue(ann, demand("Product Designer"));

        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", ann)).isEqualTo(1);
    }

    @Test
    void aDifferentDemandReplacesTheWaitingRequestInsteadOfBeingDropped() {
        requests.enqueue(ann, demand("Product Designer"));
        requests.enqueue(ann, demand("Data Engineer"));

        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ? AND status = 'QUEUED'", ann)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ? AND status = 'FAILED' AND finished_at IS NOT NULL", ann))
                .as("the old one is ended, not deleted").isEqualTo(1);
        assertThat(requests.statusOf(ann)).hasValueSatisfying(s -> {
            assertThat(s.state()).isEqualTo(State.QUEUED);
            assertThat(s.fingerprint()).isEqualTo(demand("Data Engineer").fingerprint());
        });
        assertThat(queue.claimNext(java.time.Instant.now()).orElseThrow().demand().titles()).containsExactly("Data Engineer");
    }

    @Test
    void aDifferentDemandWaitsForARunningRequestToEnd() {
        requests.enqueue(ann, demand("Product Designer"));
        queue.claimNext(java.time.Instant.now());

        requests.enqueue(ann, demand("Data Engineer"));
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", ann)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ? AND status = 'RUNNING'", ann)).isEqualTo(1);

        finish(ann, 0);
        requests.enqueue(ann, demand("Data Engineer"));
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", ann)).isEqualTo(2);
    }

    @Test
    void replacingAWaitingRequestStillCountsTowardsTheDailyCap() {
        for (String title : List.of("Product Designer", "Data Engineer", "Chef", "Pilot")) {
            requests.enqueue(ann, demand(title));
        }

        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", ann)).isEqualTo(3);
        assertThat(requests.statusOf(ann).orElseThrow().fingerprint()).isEqualTo(demand("Chef").fingerprint());
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ? AND status = 'QUEUED'", ann)).isEqualTo(1);
    }

    @Test
    void aUserMayQueueThreeRequestsInADayAndTheFourthIsDroppedUntilTheDayIsOver() {
        for (String title : List.of("Product Designer", "Data Engineer", "Chef")) {
            requests.enqueue(ann, demand(title));
            finish(ann, 0);
        }
        requests.enqueue(ann, demand("Pilot"));
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", ann)).isEqualTo(3);

        requests.enqueue(bob, demand("Pilot"));
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", bob)).as("the cap is per user").isEqualTo(1);

        age(ann, 25);
        requests.enqueue(ann, demand("Pilot"));
        assertThat(count("SELECT count(*) FROM crawl_request WHERE user_id = ?", ann)).isEqualTo(4);
    }

    @Test
    void progressShowsOnlyTheReadBoardsOfTheUsersOwnLatestRequest() {
        requests.enqueue(ann, demand("Product Designer"));
        requests.enqueue(bob, demand("Data Engineer"));
        UUID annsId = jdbc.queryForObject("SELECT id FROM crawl_request WHERE user_id = ?", UUID.class, ann);
        queue.claimNext(java.time.Instant.now());
        queue.planned(annsId, 3);
        queue.boardDone(annsId, new BoardOutcome("greenhouse:acme", "Acme", "acme.com", true, false, 4), java.time.Instant.now());
        queue.boardDone(annsId, new BoardOutcome("greenhouse:beta", "Beta", null, false, false, 0), java.time.Instant.now());

        CrawlRequests.Progress progress = requests.progressOf(ann).orElseThrow();

        assertThat(progress.boardsPlanned()).isEqualTo(3);
        assertThat(progress.boardsDone()).isEqualTo(2);
        assertThat(progress.boards()).extracting(CrawlRequests.BoardProgress::company).containsExactly("Acme");
        assertThat(progress.boards().get(0).jobsFound()).isEqualTo(4);
        assertThat(requests.progressOf(bob).orElseThrow().boards()).isEmpty();
        assertThat(requests.progressOf(UUID.randomUUID())).isEmpty();
    }

    @Test
    void aBoardRecordedTwiceCountsOnce() {
        requests.enqueue(ann, demand("Product Designer"));
        UUID id = queue.claimNext(java.time.Instant.now()).orElseThrow().id();
        BoardOutcome outcome = new BoardOutcome("greenhouse:acme", "Acme", null, true, false, 4);

        queue.boardDone(id, outcome, java.time.Instant.now());
        queue.boardDone(id, outcome, java.time.Instant.now());

        assertThat(count("SELECT boards_done FROM crawl_request WHERE id = ?", id)).isEqualTo(1);
        assertThat(count("SELECT jobs_added FROM crawl_request WHERE id = ?", id)).isEqualTo(4);
    }

    @Test
    void purgeDeletesRequestsFinishedBeforeTheCutoffWithTheirBoardsAndKeepsTheRest() {
        requests.enqueue(ann, demand("Product Designer"));
        UUID old = queue.claimNext(java.time.Instant.now()).orElseThrow().id();
        queue.boardDone(old, new BoardOutcome("greenhouse:acme", "Acme", null, true, false, 1), java.time.Instant.now());
        finish(ann, 24 * 31);
        requests.enqueue(ann, demand("Data Engineer"));
        finish(ann, 24 * 29);
        requests.enqueue(ann, demand("Chef"));
        requests.enqueue(bob, demand("Pilot"));
        queue.claimNext(java.time.Instant.now());

        int deleted = requests.purgeFinishedBefore(java.time.Instant.now().minus(java.time.Duration.ofDays(30)));

        assertThat(deleted).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM crawl_request")).as("29 days old, open and running stay").isEqualTo(3);
        assertThat(count("SELECT count(*) FROM crawl_request_board")).isZero();
    }

    @Test
    void deletingAUserDeletesTheirRequests() {
        requests.enqueue(ann, demand("Product Designer"));

        jdbc.update("DELETE FROM users WHERE id = ?", ann);

        assertThat(count("SELECT count(*) FROM crawl_request")).isZero();
    }

    @Test
    void logsHoldNoTitleOrPlace() {
        try (LogCapture logs = new LogCapture("design.seekfolio")) {
            requests.enqueue(ann, new Demand(Set.of("Zanzibar Wrangler"), List.of(new Place("ZZ", "Qwertyland", "Xylophone City"))));
            requests.enqueue(ann, new Demand(Set.of("Zanzibar Wrangler"), List.of(new Place("ZZ", "Qwertyland", "Xylophone City"))));

            assertThat(logs.text()).contains("crawl request").doesNotContain("Zanzibar").doesNotContain("Qwertyland")
                    .doesNotContain("Xylophone");
        }
    }

    @Test
    void theDatabaseNeverHoldsMoreThanOneOpenRequestPerUser() {
        requests.enqueue(ann, demand("Product Designer"));
        UUID id = UUID.randomUUID();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO crawl_request (id, user_id, titles, places, fingerprint, status, created_at) "
                        + "VALUES (?, ?, '[]', '[]', 'x', 'RUNNING', now())", id, ann))
                .hasMessageContaining("crawl_request_one_open");
    }
}
