package design.seekfolio.ingest;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import design.seekfolio.jobs.CrawlSuccessRepository;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobRepository;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.PostedPrecision;
import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** The sweep against a real PostgreSQL, migrated by the real Flyway scripts. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ClosureSweepIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String LYFT = "greenhouse:lyft";
    private static final String FIGMA = "greenhouse:figma";
    private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-02T10:00:00Z");
    private static final Instant T3 = Instant.parse("2026-12-03T10:00:00Z");
    private static final Instant T4 = Instant.parse("2026-12-04T10:00:00Z");
    private static final Instant T5 = Instant.parse("2026-12-05T10:00:00Z");

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @Autowired
    private JobRepository jobs;

    @Autowired
    private CrawlSuccessRepository successes;

    @Autowired
    private ClosureSweep sweep;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        awaitConnectable();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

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

    @BeforeEach
    void clean() {
        jdbc.getJdbcTemplate().update("DELETE FROM job");
        jdbc.getJdbcTemplate().update("DELETE FROM crawl_board_success");
    }

    private static Job job(String source, String id, Instant seenAt) {
        String token = source.substring(source.indexOf(':') + 1);
        return Job.of("gh-" + token + "-" + id, source, id, "Co", "Designer " + id, "Remote", "remote", false, null,
                T1, PostedPrecision.TIMESTAMP, "https://example.com/" + id, "desc",
                Salary.of(100_000, 120_000, "USD", PayPeriod.YEAR), T1, seenAt, seenAt, null);
    }

    /** One successful crawl of one board that lists exactly {@code ids}. */
    private void crawl(String source, Instant start, String... ids) {
        jobs.upsertAll(Arrays.stream(ids).map(id -> job(source, id, start)).toList());
        sweep.run(start, List.of(
                new BoardQuality(source, ids.length, ids.length, 0, ids.length, 0, 0, ids.length == 0, false)));
    }

    private boolean isOpen(String source, String id) {
        return jobs.findAllOpen().stream().anyMatch(j -> j.source().equals(source) && j.sourceJobId().equals(id));
    }

    @Test
    void jobAbsentFromThreeConsecutiveCrawlsIsClosed() {
        crawl(LYFT, T1, "1", "2");
        crawl(LYFT, T2, "2");
        crawl(LYFT, T3, "2");
        crawl(LYFT, T4, "2");

        assertThat(isOpen(LYFT, "1")).isFalse();
        assertThat(isOpen(LYFT, "2")).isTrue();
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM job", Integer.class))
                .as("closed, not deleted").isEqualTo(2);
    }

    @Test
    void jobAbsentFromTwoCrawlsStaysOpen() {
        crawl(LYFT, T1, "1", "2");
        crawl(LYFT, T2, "2");
        crawl(LYFT, T3, "2");

        assertThat(isOpen(LYFT, "1")).isTrue();
    }

    @Test
    void nothingIsClosedBeforeTheBoardHasThreeSuccessesOnRecord() {
        jobs.upsertAll(List.of(job(LYFT, "old", T1.minusSeconds(86_400L * 30))));
        crawl(LYFT, T2, "2");
        crawl(LYFT, T3, "2");

        assertThat(isOpen(LYFT, "old")).isTrue();
    }

    @Test
    void jobIsNotClosedWhenItsSourceFailedTheCrawl() {
        crawl(LYFT, T1, "1");
        crawl(LYFT, T2, "2");
        crawl(LYFT, T3, "2");
        // The Lyft board fails at T4: it is not handed to the sweep, only Figma is.
        crawl(FIGMA, T4, "9");
        assertThat(isOpen(LYFT, "1")).isTrue();
        assertThat(successes.latest(LYFT, 5)).containsExactly(T3, T2, T1);

        // The next successful crawl of Lyft closes it, so the posting was only spared by the failure.
        crawl(LYFT, T5, "2");
        assertThat(isOpen(LYFT, "1")).isFalse();
    }

    @Test
    void anEmptyAnswerFromABoardWithOpenPostingsClosesNothingAndIsNotRecorded() {
        crawl(LYFT, T1, "1");
        crawl(LYFT, T2, "1");
        crawl(LYFT, T3, "1");

        List<BoardQuality> out = sweep.run(T4, List.of(new BoardQuality(LYFT, 0, 0, 0, 0, 0, 0, true, false)));

        assertThat(out).singleElement().satisfies(q -> assertThat(q.closureHeld()).isTrue());
        assertThat(isOpen(LYFT, "1")).isTrue();
        assertThat(successes.latest(LYFT, 5)).containsExactly(T3, T2, T1);
    }

    @Test
    void aBoardWithNothingStoredAnswersEmptyWithoutBeingHeld() {
        List<BoardQuality> out = sweep.run(T1, List.of(new BoardQuality(LYFT, 0, 0, 0, 0, 0, 0, true, false)));

        assertThat(out).singleElement().satisfies(q -> assertThat(q.closureHeld()).isFalse());
        assertThat(successes.latest(LYFT, 5)).containsExactly(T1);
    }

    @Test
    void aClosedPostingIsReopenedWhenItsBoardListsItAgain() {
        crawl(LYFT, T1, "1", "2");
        crawl(LYFT, T2, "2");
        crawl(LYFT, T3, "2");
        crawl(LYFT, T4, "2");
        assertThat(isOpen(LYFT, "1")).isFalse();

        crawl(LYFT, T5, "1", "2");

        assertThat(isOpen(LYFT, "1")).isTrue();
    }

    @Test
    void onlyTheLatestThreeSuccessesPerBoardAreKept() {
        successes.record(LYFT, T1, 3);
        successes.record(LYFT, T2, 3);
        successes.record(LYFT, T3, 3);
        successes.record(LYFT, T4, 3);
        successes.record(LYFT, T4, 3);
        successes.record(FIGMA, T1, 3);

        assertThat(successes.latest(LYFT, 10)).containsExactly(T4, T3, T2);
        assertThat(successes.latest(FIGMA, 10)).containsExactly(T1);
    }
}
