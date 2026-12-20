package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobRawStore;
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

/** The 60-day retention against a real PostgreSQL, migrated by the real Flyway scripts. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RetentionServiceIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String SOURCE = "greenhouse:lyft";

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @Autowired
    private JobRepository jobs;

    @Autowired
    private JobRawStore raw;

    @Autowired
    private RetentionService retention;

    @Autowired
    private Clock clock;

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
        jdbc.getJdbcTemplate().update("DELETE FROM job"); // job_raw goes with it
    }

    /** A posting with a raw payload, closed {@code closedDaysAgo} days (and an hour) ago, or open when null. */
    private void posting(String id, Integer closedDaysAgo) {
        Instant now = clock.instant();
        jobs.upsertAll(List.of(Job.of("gh-lyft-" + id, SOURCE, id, "Co", "Designer " + id, "Remote", "remote", false,
                null, now, PostedPrecision.TIMESTAMP, "https://example.com/" + id, "desc",
                Salary.of(100_000, 120_000, "USD", PayPeriod.YEAR), now, now, now, null)));
        raw.upsertAll(List.of(new JobRawStore.Entry(SOURCE, id, "{\"id\":\"" + id + "\"}")), now);
        if (closedDaysAgo != null) {
            jdbc.getJdbcTemplate().update("UPDATE job SET closed_at = ? WHERE source_job_id = ?",
                    java.sql.Timestamp.from(now.minus(closedDaysAgo, ChronoUnit.DAYS).minus(1, ChronoUnit.HOURS)), id);
        }
    }

    private int count(String sql) {
        return jdbc.getJdbcTemplate().queryForObject(sql, Integer.class);
    }

    private boolean exists(String id) {
        return jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM job WHERE source_job_id = ?", Integer.class, id) == 1;
    }

    @Test
    void deletesPostingsClosedLongerThanSixtyDaysWithTheirRawPayloads() {
        posting("old", 61);
        posting("recent", 59);
        posting("open", null);

        assertThat(retention.purgeExpired()).isEqualTo(1);

        assertThat(exists("old")).isFalse();
        assertThat(exists("recent")).isTrue();
        assertThat(exists("open")).isTrue();
        assertThat(count("SELECT count(*) FROM job_raw")).as("the deleted posting's raw row went with it")
                .isEqualTo(2);
    }

    @Test
    void anOpenPostingIsNeverDeletedHoweverOld() {
        posting("ancient", null);
        jdbc.getJdbcTemplate().update("UPDATE job SET first_seen_at = first_seen_at - interval '400 days'");

        assertThat(retention.purgeExpired()).isZero();

        assertThat(exists("ancient")).isTrue();
    }

    @Test
    void deletesInBatchesUntilNothingExpiredIsLeft() {
        for (int i = 0; i < 5; i++) {
            posting("old" + i, 90);
        }
        posting("recent", 10);

        int deleted = jobs.deleteClosedBefore(clock.instant().minus(60, ChronoUnit.DAYS), 2);

        assertThat(deleted).isEqualTo(5);
        assertThat(count("SELECT count(*) FROM job")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM job_raw")).isEqualTo(1);
    }

    @Test
    void zeroDisablesDeletion() {
        posting("old", 400);
        RetentionService disabled = new RetentionService(new IngestProperties(List.of(), null, null, null, null,
                null, null, null, new IngestProperties.Retention(0)), jobs, clock);

        assertThat(disabled.purgeExpired()).isZero();

        assertThat(exists("old")).isTrue();
        assertThat(count("SELECT count(*) FROM job_raw")).isEqualTo(1);
    }
}
