package design.seekfolio.jobs;

import java.time.Instant;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs against a real PostgreSQL (Testcontainers), migrated by the real Flyway
 * scripts. Schema is never validated against any other database.
 */
@Testcontainers
class JdbcJobRepositoryIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String LYFT = "greenhouse:lyft";
    private static final String FIGMA = "greenhouse:figma";
    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-02T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-03T10:00:00Z");
    private static final Instant POSTED = Instant.parse("2026-12-01T09:00:00Z");

    private static NamedParameterJdbcTemplate jdbc;
    private JdbcJobRepository repository;

    /**
     * Some container runtimes (Rancher Desktop) publish a mapped port a moment
     * after the container reports ready, so the first connection can be refused.
     */
    private static void awaitConnectable() throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        while (true) {
            try (java.sql.Connection ignored = java.sql.DriverManager.getConnection(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
                return;
            } catch (java.sql.SQLException e) {
                if (System.nanoTime() > deadline) {
                    throw e;
                }
                Thread.sleep(250);
            }
        }
    }

    @BeforeAll
    static void migrate() throws Exception {
        awaitConnectable();
        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        jdbc = new NamedParameterJdbcTemplate(ds);
    }

    @BeforeEach
    void cleanTable() {
        jdbc.getJdbcTemplate().update("DELETE FROM job");
        repository = new JdbcJobRepository(jdbc);
    }

    private static Job job(String source, String sourceJobId, String title, Instant seenAt) {
        return jobFull(source, sourceJobId, title, "desc", POSTED, PostedPrecision.TIMESTAMP,
                new Salary(180_000, 220_000, "USD"), T0, seenAt, seenAt);
    }

    private static Job jobFull(String source, String sourceJobId, String title, String description,
            Instant postedAt, PostedPrecision precision, Salary salary, Instant sourceUpdatedAt,
            Instant firstSeen, Instant lastSeen) {
        String token = source.substring(source.indexOf(':') + 1);
        return Job.of("gh-" + token + "-" + sourceJobId, source, sourceJobId, "Co", title,
                "Remote", "remote", false, postedAt, precision, "https://example.com/" + sourceJobId,
                description, salary, sourceUpdatedAt, firstSeen, lastSeen, null);
    }

    private static Job byId(List<Job> jobs, String id) {
        return jobs.stream().filter(j -> j.id().equals(id)).findFirst().orElseThrow();
    }

    private Instant closedAtOf(String id) {
        return jdbc.getJdbcTemplate().queryForObject(
                "SELECT closed_at FROM job WHERE id = ?", java.sql.Timestamp.class, id).toInstant();
    }

    @Test
    void upsertInsertsNewJob() {
        Job j = job(LYFT, "1", "Engineer", T0);
        repository.upsertAll(List.of(j));
        assertThat(repository.findAllOpen()).containsExactly(j);
    }

    @Test
    void upsertOnExistingNaturalKeyUpdatesAndBumpsLastSeenAt() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0)));
        repository.upsertAll(List.of(job(LYFT, "1", "Senior Engineer", T1)));

        List<Job> open = repository.findAllOpen();
        assertThat(open).hasSize(1);
        assertThat(open.get(0).title()).isEqualTo("Senior Engineer");
        assertThat(open.get(0).lastSeenAt()).isEqualTo(T1);
        assertThat(open.get(0).firstSeenAt()).isEqualTo(T0);
        assertThat(open.get(0).contentHash())
                .isEqualTo(job(LYFT, "1", "Senior Engineer", T1).contentHash());
    }

    @Test
    void upsertWithUnchangedContentHashDoesNotChangeUpdatedFields() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0)));
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T1)));

        Job stored = repository.findAllOpen().get(0);
        assertThat(stored.title()).isEqualTo("Engineer");
        assertThat(stored.lastSeenAt()).isEqualTo(T1);
        assertThat(stored.firstSeenAt()).isEqualTo(T0);
    }

    @Test
    void unchangedHashIsAGenuineNoOpOnContentColumns() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0)));
        jdbc.getJdbcTemplate().update(
                "UPDATE job SET title = 'SENTINEL', description_text = 'SENTINEL', "
                        + "source_updated_at = '2000-01-01T00:00:00Z' WHERE id = 'gh-lyft-1'");

        // Same hash, but different source_updated_at: the hash excludes it, so the
        // write must still be skipped entirely.
        repository.upsertAll(List.of(jobFull(LYFT, "1", "Engineer", "desc", POSTED,
                PostedPrecision.TIMESTAMP, new Salary(180_000, 220_000, "USD"), T2, T0, T1)));

        Job stored = repository.findAllOpen().get(0);
        assertThat(stored.title()).isEqualTo("SENTINEL");
        assertThat(stored.descriptionText()).isEqualTo("SENTINEL");
        assertThat(stored.sourceUpdatedAt()).isEqualTo(Instant.parse("2000-01-01T00:00:00Z"));
        assertThat(stored.lastSeenAt()).isEqualTo(T1);
    }

    @Test
    void duplicateNaturalKeyWithinOneBatchConvergesWithoutError() {
        repository.upsertAll(List.of(
                job(LYFT, "1", "First", T0),
                job(LYFT, "2", "Other", T0),
                job(LYFT, "1", "Last", T0)));

        List<Job> open = repository.findAllOpen();
        assertThat(open).hasSize(2);
        assertThat(byId(open, "gh-lyft-1").title()).isEqualTo("Last");
    }

    @Test
    void findAllOpenExcludesClosedJobs() {
        repository.upsertAll(List.of(job(LYFT, "1", "Old", T0), job(LYFT, "2", "New", T2)));
        repository.closeNotSeenSince(LYFT, T1);

        assertThat(repository.findAllOpen()).extracting(Job::sourceJobId).containsExactly("2");
    }

    @Test
    void findAllOpenOrdersByPostedAtDescending() {
        repository.upsertAll(List.of(
                jobFull(LYFT, "1", "A", "d", T0, PostedPrecision.TIMESTAMP, null, null, T0, T0),
                jobFull(LYFT, "2", "B", "d", T2, PostedPrecision.TIMESTAMP, null, null, T0, T0),
                jobFull(LYFT, "3", "C", "d", T1, PostedPrecision.TIMESTAMP, null, null, T0, T0)));

        assertThat(repository.findAllOpen()).extracting(Job::sourceJobId).containsExactly("2", "3", "1");
    }

    @Test
    void reappearingClosedPostingIsReopened() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0)));
        repository.closeNotSeenSince(LYFT, T1);
        assertThat(repository.findAllOpen()).isEmpty();

        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T2)));

        List<Job> open = repository.findAllOpen();
        assertThat(open).hasSize(1);
        assertThat(open.get(0).closedAt()).isNull();
        assertThat(open.get(0).lastSeenAt()).isEqualTo(T2);
    }

    @Test
    void closeNotSeenSinceOnlyTouchesTheNamedBoard() {
        repository.upsertAll(List.of(job(LYFT, "1", "A", T0), job(FIGMA, "1", "B", T0)));
        repository.closeNotSeenSince(LYFT, T1);

        assertThat(repository.findAllOpen()).extracting(Job::source).containsExactly(FIGMA);
    }

    @Test
    void closeNotSeenSinceDoesNotRestampAnAlreadyClosedRow() {
        repository.upsertAll(List.of(job(LYFT, "1", "A", T0)));
        repository.closeNotSeenSince(LYFT, T1);
        Instant firstClosure = closedAtOf("gh-lyft-1");
        // A distinguishable value that a re-stamp would overwrite.
        jdbc.getJdbcTemplate().update("UPDATE job SET closed_at = '2001-01-01T00:00:00Z'");

        repository.closeNotSeenSince(LYFT, T2);

        assertThat(closedAtOf("gh-lyft-1")).isEqualTo(Instant.parse("2001-01-01T00:00:00Z"));
        assertThat(firstClosure).isNotEqualTo(Instant.parse("2001-01-01T00:00:00Z"));
    }

    @Test
    void closeNotSeenSinceKeepsRowsSeenAtOrAfterCutoff() {
        repository.upsertAll(List.of(job(LYFT, "1", "A", T1)));
        repository.closeNotSeenSince(LYFT, T1);

        assertThat(repository.findAllOpen()).hasSize(1);
    }

    @Test
    void changedHashRewritesContentColumns() {
        repository.upsertAll(List.of(jobFull(LYFT, "1", "Engineer", "old", POSTED,
                PostedPrecision.TIMESTAMP, null, T0, T0, T0)));
        Instant newPosted = Instant.parse("2026-12-01T12:00:00Z");
        repository.upsertAll(List.of(jobFull(LYFT, "1", "Staff Engineer", "new", newPosted,
                PostedPrecision.DATE, new Salary(1, 2, "USD"), T2, T0, T1)));

        Job stored = repository.findAllOpen().get(0);
        assertThat(stored.title()).isEqualTo("Staff Engineer");
        assertThat(stored.descriptionText()).isEqualTo("new");
        assertThat(stored.postedAt()).isEqualTo(newPosted);
        assertThat(stored.postedPrecision()).isEqualTo(PostedPrecision.DATE);
        assertThat(stored.salary()).isEqualTo(new Salary(1, 2, "USD"));
        assertThat(stored.sourceUpdatedAt()).isEqualTo(T2);
    }

    @Test
    void salaryRoundTripsIncludingNull() {
        Job none = jobFull(LYFT, "1", "A", "d", POSTED, PostedPrecision.TIMESTAMP, null, null, T0, T0);
        Job some = jobFull(LYFT, "2", "B", "d", POSTED, PostedPrecision.TIMESTAMP,
                new Salary(123_456, 234_567, "EUR"), null, T0, T0);
        repository.upsertAll(List.of(none, some));

        List<Job> open = repository.findAllOpen();
        assertThat(byId(open, "gh-lyft-1").salary()).isNull();
        assertThat(byId(open, "gh-lyft-2").salary()).isEqualTo(new Salary(123_456, 234_567, "EUR"));
        Integer nullCols = jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM job WHERE id = 'gh-lyft-1' AND salary_min IS NULL "
                        + "AND salary_max IS NULL AND salary_currency IS NULL", Integer.class);
        assertThat(nullCols).isEqualTo(1);
    }

    @Test
    void timestampsRoundTripWithoutLosingPrecision() {
        Instant precise = Instant.parse("2026-12-01T09:00:00.123456Z");
        Job ts = jobFull(LYFT, "1", "A", "d", precise, PostedPrecision.TIMESTAMP, null, precise, precise, precise);
        Job date = jobFull(LYFT, "2", "B", "d", Instant.parse("2026-12-01T00:00:00Z"),
                PostedPrecision.DATE, null, null, T0, T0);
        repository.upsertAll(List.of(ts, date));

        List<Job> open = repository.findAllOpen();
        Job storedTs = byId(open, "gh-lyft-1");
        assertThat(storedTs).isEqualTo(ts);
        assertThat(storedTs.postedPrecision()).isEqualTo(PostedPrecision.TIMESTAMP);
        assertThat(byId(open, "gh-lyft-2").postedPrecision()).isEqualTo(PostedPrecision.DATE);
        assertThat(byId(open, "gh-lyft-2").sourceUpdatedAt()).isNull();
    }

    @Test
    void emptyBatchIsANoOp() {
        repository.upsertAll(List.of());
        assertThat(repository.findAllOpen()).isEmpty();
    }
}
