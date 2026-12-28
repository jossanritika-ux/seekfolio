package design.seekfolio.jobs;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Runs against a real PostgreSQL (Testcontainers), migrated by the real Flyway
 * scripts, inside a real Spring context so that {@code @Transactional} on the
 * repository is applied through its proxy. Schema is never validated against any
 * other database.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class JdbcJobRepositoryIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String LYFT = "greenhouse:lyft";
    private static final String FIGMA = "greenhouse:figma";
    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-02T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-03T10:00:00Z");
    private static final Instant POSTED = Instant.parse("2026-12-01T09:00:00Z");

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @Autowired
    private JobRepository repository;

    @Autowired
    private JobRawStore rawStore;

    @Autowired
    private CrawlStatusRepository crawlStatus;

    /**
     * Some container runtimes (Rancher Desktop) publish a mapped port a moment
     * after the container reports ready, so the first connection can be refused.
     */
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
    }

    @BeforeEach
    void cleanTable() {
        jdbc.getJdbcTemplate().update("DELETE FROM job"); // job_raw goes with it
        jdbc.getJdbcTemplate().update("DELETE FROM crawl_status");
    }

    private static Job job(String source, String sourceJobId, String title, Instant seenAt) {
        return jobFull(source, sourceJobId, title, "desc", POSTED, PostedPrecision.TIMESTAMP,
                Salary.of(180_000, 220_000, "USD", PayPeriod.YEAR), T0, seenAt, seenAt);
    }

    private static Job jobFull(String source, String sourceJobId, String title, String description,
            Instant postedAt, PostedPrecision precision, Salary salary, Instant sourceUpdatedAt,
            Instant firstSeen, Instant lastSeen) {
        String token = source.substring(source.indexOf(':') + 1);
        return Job.of("gh-" + token + "-" + sourceJobId, source, sourceJobId, "Co", title,
                "Remote", "remote", false, null, postedAt, precision, "https://example.com/" + sourceJobId,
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
    void theListReadSavesANoteOnceAndWritesItAgainOnlyWhenTheTextChanges() {
        repository.upsertAll(List.of(jobFull(LYFT, "1", "Engineer", "5+ years of design experience with Figma and SQL",
                POSTED, PostedPrecision.TIMESTAMP, null, T0, T0, T0)));

        ListingSource.Listing first = ((ListingSource) repository).findAllOpenListings().get(0);
        assertThat(first.signals()).isEqualTo(new JobSignals(5, List.of("Figma", "SQL"), null));
        assertThat(first.job().descriptionText()).isEmpty();

        // A saved note is what is served: the text is not read again.
        jdbc.getJdbcTemplate().update("UPDATE job_signal SET years_required = 9");
        assertThat(((ListingSource) repository).findAllOpenListings().get(0).signals().yearsRequired()).isEqualTo(9);

        jdbc.getJdbcTemplate().update("UPDATE job SET description_text = 'We are unable to sponsor visas.'");
        assertThat(((ListingSource) repository).findAllOpenListings().get(0).signals()).isEqualTo(new JobSignals(null, List.of(), "no"));
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM job_signal", Integer.class)).isOne();
    }

    @Test
    void visitOpenTitledHandsOverOnlyOpenTitledPostingsWithoutTheirTextAndStopsWhenAsked() {
        repository.upsertAll(List.of(jobFull(LYFT, "1", "Senior Product Designer", "long text", POSTED,
                        PostedPrecision.TIMESTAMP, null, T0, T0, T0),
                jobFull(LYFT, "2", "PRODUCT DESIGNER II", "long text", POSTED.plusSeconds(60), PostedPrecision.TIMESTAMP,
                        null, T0, T0, T0),
                jobFull(LYFT, "3", "Backend Engineer", "long text", POSTED, PostedPrecision.TIMESTAMP, null, T0, T0, T0),
                jobFull(LYFT, "4", "Product Designer", "long text", POSTED, PostedPrecision.TIMESTAMP, null, T0, T0, T0),
                jobFull(LYFT, "5", "100%_Designer", "long text", POSTED, PostedPrecision.TIMESTAMP, null, T0, T0, T0)));
        jdbc.getJdbcTemplate().update("UPDATE job SET closed_at = ? WHERE source_job_id = '4'", java.sql.Timestamp.from(T1));

        List<Job> seen = new java.util.ArrayList<>();
        repository.visitOpenTitled(List.of("product designer", "%_"), job -> seen.add(job));
        assertThat(seen).extracting(Job::sourceJobId).containsExactly("2", "1", "5");
        assertThat(seen).allSatisfy(job -> assertThat(job.descriptionText()).isEmpty());
        assertThat(seen.get(0).places()).isNotNull();

        List<Job> first = new java.util.ArrayList<>();
        repository.visitOpenTitled(List.of("product designer"), job -> !first.add(job));
        assertThat(first).hasSize(1);

        repository.visitOpenTitled(List.of(), job -> {
            throw new AssertionError("no word, no posting");
        });
    }

    @Test
    void openJobsFirstSeenAfterListsOnlyOpenPostingsSeenStrictlyAfterTheMomentNewestFirst() {
        repository.upsertAll(List.of(job(LYFT, "old", "Engineer", T0), job(LYFT, "mid", "Engineer", T1),
                job(LYFT, "new", "Engineer", T2), job(LYFT, "gone", "Engineer", T2)));
        jdbc.getJdbcTemplate().update("UPDATE job SET closed_at = ? WHERE source_job_id = 'gone'",
                java.sql.Timestamp.from(T2));

        assertThat(repository.openJobsFirstSeenAfter(T0)).extracting(Job::sourceJobId).containsExactly("new", "mid");
        assertThat(repository.openJobsFirstSeenAfter(T2)).isEmpty();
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
        // Every content column gets a value the incoming job does not carry.
        jdbc.getJdbcTemplate().update(
                "UPDATE job SET company = 'S-company', title = 'S-title', location = 'S-location', "
                        + "workplace = 'S-workplace', foreign_only = true, country = 'ZZ', "
                        + "posted_at = '2001-02-03T04:05:06.789012Z', posted_precision = 'DATE', "
                        + "url = 'S-url', description_text = 'S-description', "
                        + "salary_min = 7, salary_max = 8, salary_currency = 'ZZZ', salary_period = 'HOUR', "
                        + "source_updated_at = '2000-01-01T00:00:00Z' WHERE id = 'gh-lyft-1'");

        // Same hash, but different source_updated_at: the hash excludes it, so the
        // write must still be skipped entirely.
        repository.upsertAll(List.of(jobFull(LYFT, "1", "Engineer", "desc", POSTED,
                PostedPrecision.TIMESTAMP, Salary.of(180_000, 220_000, "USD", PayPeriod.YEAR), T2, T0, T1)));

        Job stored = repository.findAllOpen().get(0);
        assertThat(stored.company()).isEqualTo("S-company");
        assertThat(stored.title()).isEqualTo("S-title");
        assertThat(stored.location()).isEqualTo("S-location");
        assertThat(stored.workplace()).isEqualTo("S-workplace");
        assertThat(stored.foreignOnly()).isTrue();
        assertThat(stored.country()).isEqualTo("ZZ");
        assertThat(stored.postedAt()).isEqualTo(Instant.parse("2001-02-03T04:05:06.789012Z"));
        assertThat(stored.postedPrecision()).isEqualTo(PostedPrecision.DATE);
        assertThat(stored.url()).isEqualTo("S-url");
        assertThat(stored.descriptionText()).isEqualTo("S-description");
        assertThat(stored.salary()).isEqualTo(Salary.of(7, 8, "ZZZ", PayPeriod.HOUR));
        assertThat(stored.sourceUpdatedAt()).isEqualTo(Instant.parse("2000-01-01T00:00:00Z"));
        assertThat(stored.lastSeenAt()).isEqualTo(T1);
    }

    @Test
    void lastSeenAtNeverMovesBackwards() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T2)));
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T1)));

        assertThat(repository.findAllOpen().get(0).lastSeenAt()).isEqualTo(T2);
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
        repository.upsertAll(List.of(job(LYFT, "1", "A", T0), job(FIGMA, "1", "B", T0),
                // A board whose name merely starts with the closed board's name.
                job("greenhouse:lyft2", "1", "C", T0)));
        repository.closeNotSeenSince(LYFT, T1);

        assertThat(repository.findAllOpen()).extracting(Job::source)
                .containsExactlyInAnyOrder(FIGMA, "greenhouse:lyft2");
    }

    @Test
    void closeNotSeenSinceStampsClosedAtFromTheInjectedClock() {
        Instant stamp = Instant.parse("2026-12-10T08:09:10.123456Z");
        repository.upsertAll(List.of(job(LYFT, "1", "A", T0)));

        new JdbcJobRepository(jdbc, Clock.fixed(stamp, ZoneOffset.UTC)).closeNotSeenSince(LYFT, T1);

        assertThat(closedAtOf("gh-lyft-1")).isEqualTo(stamp);
    }

    @Test
    void closeNotSeenSinceDoesNotRestampAnAlreadyClosedRow() {
        Instant firstClosure = Instant.parse("2026-12-10T00:00:00Z");
        repository.upsertAll(List.of(job(LYFT, "1", "A", T0)));
        new JdbcJobRepository(jdbc, Clock.fixed(firstClosure, ZoneOffset.UTC)).closeNotSeenSince(LYFT, T1);

        new JdbcJobRepository(jdbc, Clock.fixed(Instant.parse("2026-12-20T00:00:00Z"), ZoneOffset.UTC))
                .closeNotSeenSince(LYFT, T2);

        assertThat(closedAtOf("gh-lyft-1")).isEqualTo(firstClosure);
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
                PostedPrecision.DATE, Salary.of(1, 2, "USD", PayPeriod.YEAR), T2, T0, T1)));

        Job stored = repository.findAllOpen().get(0);
        assertThat(stored.title()).isEqualTo("Staff Engineer");
        assertThat(stored.descriptionText()).isEqualTo("new");
        assertThat(stored.postedAt()).isEqualTo(newPosted);
        assertThat(stored.postedPrecision()).isEqualTo(PostedPrecision.DATE);
        assertThat(stored.salary()).isEqualTo(Salary.of(1, 2, "USD", PayPeriod.YEAR));
        assertThat(stored.sourceUpdatedAt()).isEqualTo(T2);
    }

    @Test
    void changedHashRewritesSalaryWhenOnlyThePeriodChanges() {
        repository.upsertAll(List.of(jobFull(LYFT, "1", "Engineer", "d", POSTED,
                PostedPrecision.TIMESTAMP, Salary.of(5_000, 6_000, "USD", PayPeriod.YEAR), T0, T0, T0)));
        repository.upsertAll(List.of(jobFull(LYFT, "1", "Engineer", "d", POSTED,
                PostedPrecision.TIMESTAMP, Salary.of(5_000, 6_000, "USD", PayPeriod.MONTH), T0, T0, T1)));

        assertThat(repository.findAllOpen().get(0).salary())
                .isEqualTo(Salary.of(5_000, 6_000, "USD", PayPeriod.MONTH));
    }

    @Test
    void changedHashClearsSalaryAndSourceUpdatedAtWhenTheyDisappear() {
        repository.upsertAll(List.of(jobFull(LYFT, "1", "Engineer", "d", POSTED,
                PostedPrecision.TIMESTAMP, Salary.of(1, 2, "USD", PayPeriod.YEAR), T0, T0, T0)));
        repository.upsertAll(List.of(jobFull(LYFT, "1", "Engineer", "d", POSTED,
                PostedPrecision.TIMESTAMP, null, null, T0, T1)));

        Job stored = repository.findAllOpen().get(0);
        assertThat(stored.salary()).isNull();
        assertThat(stored.sourceUpdatedAt()).isNull();
    }

    @Test
    void insertIgnoresAClosedAtCarriedOnTheJob() {
        Job base = job(LYFT, "1", "Engineer", T0);
        Job carryingClosedAt = Job.of(base.id(), base.source(), base.sourceJobId(), base.company(),
                base.title(), base.location(), base.workplace(), base.foreignOnly(), base.country(), base.postedAt(),
                base.postedPrecision(), base.url(), base.descriptionText(), base.salary(),
                base.sourceUpdatedAt(), base.firstSeenAt(), base.lastSeenAt(), T1);
        repository.upsertAll(List.of(carryingClosedAt));

        assertThat(repository.findAllOpen()).singleElement().satisfies(j -> assertThat(j.closedAt()).isNull());
    }

    @Test
    void aBatchWithOneRejectedRowStoresNoRowAndLeaksNoContent() {
        String secret = "SECRET-DESCRIPTION-9f3a";
        Job nullCompany = jobFull(FIGMA, "3", "T", secret, POSTED, PostedPrecision.TIMESTAMP, null, null, T0, T0);
        Job poisoned = Job.of(nullCompany.id(), nullCompany.source(), nullCompany.sourceJobId(), null,
                nullCompany.title(), nullCompany.location(), nullCompany.workplace(), false, null, POSTED,
                PostedPrecision.TIMESTAMP, nullCompany.url(), secret, null, null, T0, T0, null);

        assertThatThrownBy(() -> repository.upsertAll(List.of(
                job(LYFT, "1", "A", T0), job(LYFT, "2", "B", T0), poisoned)))
                .isInstanceOf(JobPersistenceException.class)
                .hasNoCause()
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain(secret)
                        .contains(FIGMA, LYFT, "batchSize=3", "sqlState=23502"));

        assertThat(repository.findAllOpen()).isEmpty();
    }

    @Test
    void aFailedCloseNamesTheBoardButNotTheDriverMessage() {
        DriverManagerDataSource unreachable = new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:1/none", "u", "SECRET-PASSWORD-77");
        JdbcJobRepository broken = new JdbcJobRepository(
                new NamedParameterJdbcTemplate(unreachable), Clock.systemUTC());

        assertThatThrownBy(() -> broken.closeNotSeenSince(LYFT, T1))
                .isInstanceOf(JobPersistenceException.class)
                .hasNoCause()
                .hasMessageContaining(LYFT)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRET-PASSWORD-77"));
    }

    @Test
    void decimalAmountsAndEveryPeriodRoundTrip() {
        PayPeriod[] periods = PayPeriod.values();
        java.util.ArrayList<Job> jobs = new java.util.ArrayList<>();
        for (int i = 0; i < periods.length; i++) {
            jobs.add(jobFull(LYFT, "p" + i, "T", "d", POSTED, PostedPrecision.TIMESTAMP,
                    new Salary(new java.math.BigDecimal("22.50"), new java.math.BigDecimal("28.75"), "GBP", periods[i]),
                    null, T0, T0));
        }
        repository.upsertAll(jobs);

        List<Job> open = repository.findAllOpen();
        for (int i = 0; i < periods.length; i++) {
            Salary stored = byId(open, "gh-lyft-p" + i).salary();
            assertThat(stored.period()).isEqualTo(periods[i]);
            assertThat(stored.min()).isEqualTo(new java.math.BigDecimal("22.50"));
            assertThat(stored.max()).isEqualTo(new java.math.BigDecimal("28.75"));
            assertThat(stored.currency()).isEqualTo("GBP");
        }
    }

    @Test
    void salaryColumnsMustBeAllSetOrAllNullAndPeriodAndCurrencyMustBeValid() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0)));
        String id = "gh-lyft-1";
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.getJdbcTemplate().update(
                "UPDATE job SET salary_period = NULL WHERE id = ?", id)).isNotNull();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.getJdbcTemplate().update(
                "UPDATE job SET salary_period = 'FORTNIGHT' WHERE id = ?", id)).isNotNull();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.getJdbcTemplate().update(
                "UPDATE job SET salary_currency = 'usd' WHERE id = ?", id)).isNotNull();
    }

    @Test
    void aJobNormalizedFromTextWithANulCharacterIsStored() {
        design.seekfolio.ingest.RawPosting raw = new design.seekfolio.ingest.RawPosting("gh-lyft-9", LYFT, "9",
                "Co", "Eng", "Remote", "remote", "2026-12-01T09:00:00+00:00", "https://example.com/9",
                "desc with a \u0000 NUL", null, null, null, null, null);
        Job job = new design.seekfolio.ingest.Normalizer(Clock.fixed(T0, ZoneOffset.UTC)).normalize(raw).orElseThrow();

        repository.upsertAll(List.of(job));

        assertThat(repository.findAllOpen()).singleElement()
                .satisfies(stored -> assertThat(stored.descriptionText()).isEqualTo("desc with a  NUL"));
    }

    @Test
    void aPostingWhoseStatedSalaryWasInvalidIsStoredWithoutSalary() {
        java.math.BigDecimal huge = new java.math.BigDecimal("1000000000000000");
        java.math.BigDecimal ok = new java.math.BigDecimal("100000");
        List<Job> jobs = new java.util.ArrayList<>();
        Salary[] bad = {
                new Salary(new java.math.BigDecimal("180000"), ok, "USD", PayPeriod.YEAR),
                new Salary(ok, huge, "USD", PayPeriod.YEAR),
                new Salary(new java.math.BigDecimal("-1"), ok, "USD", PayPeriod.YEAR),
                new Salary(ok, ok, "ZZZ", PayPeriod.YEAR)};
        for (int i = 0; i < bad.length; i++) {
            design.seekfolio.ingest.RawPosting raw = new design.seekfolio.ingest.RawPosting("gh-lyft-b" + i, LYFT,
                    "b" + i, "Co", "Eng", "Remote", "remote", "2026-12-01T09:00:00+00:00", "https://example.com/b",
                    null, "<p>d</p>", bad[i], null, null, null);
            jobs.add(new design.seekfolio.ingest.Normalizer(Clock.fixed(T0, ZoneOffset.UTC)).normalize(raw).orElseThrow());
        }

        repository.upsertAll(jobs);

        assertThat(repository.findAllOpen()).hasSize(bad.length).allSatisfy(j -> assertThat(j.salary()).isNull());
    }

    @Test
    void countryRoundTripsIncludingNull() {
        Job none = jobFull(LYFT, "1", "A", "d", POSTED, PostedPrecision.TIMESTAMP, null, null, T0, T0);
        Job ca = withCountry(jobFull(LYFT, "2", "B", "d", POSTED, PostedPrecision.TIMESTAMP, null, null, T0, T0), "CA");
        repository.upsertAll(List.of(none, ca));

        List<Job> open = repository.findAllOpen();
        assertThat(byId(open, "gh-lyft-1").country()).isNull();
        assertThat(byId(open, "gh-lyft-2").country()).isEqualTo("CA");
    }

    @Test
    void aCountryOnlyChangeRewritesTheRowAndAnUnchangedOneDoesNot() {
        Job us = withCountry(job(LYFT, "1", "Engineer", T0), "US");
        repository.upsertAll(List.of(us));
        repository.upsertAll(List.of(withCountry(job(LYFT, "1", "Engineer", T1), "CA")));
        assertThat(repository.findAllOpen().get(0).country()).isEqualTo("CA");

        repository.upsertAll(List.of(withCountry(job(LYFT, "1", "Engineer", T2), null)));
        assertThat(repository.findAllOpen().get(0).country()).isNull();
    }

    @Test
    void countryMustBeTwoUpperCaseLetters() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0)));
        assertThatThrownBy(() -> jdbc.getJdbcTemplate().update("UPDATE job SET country = 'ca' WHERE id = 'gh-lyft-1'"))
                .isNotNull();
        assertThatThrownBy(() -> jdbc.getJdbcTemplate().update("UPDATE job SET country = 'C1' WHERE id = 'gh-lyft-1'"))
                .isNotNull();
    }

    @Test
    void countriesRoundTripSortedAndNeverNull() {
        Job none = jobFull(LYFT, "1", "A", "d", POSTED, PostedPrecision.TIMESTAMP, null, null, T0, T0);
        Job several = withCountries(withCountry(none, "US"), List.of("CA", "US", "IN"));
        repository.upsertAll(List.of(withCountries(none, List.of()), withId(several, "2")));

        List<Job> open = repository.findAllOpen();
        assertThat(byId(open, "gh-lyft-1").countries()).isEmpty();
        assertThat(byId(open, "gh-lyft-2").countries()).containsExactly("CA", "IN", "US");
    }

    @Test
    void aCountriesOnlyChangeRewritesTheRow() {
        Job base = job(LYFT, "1", "Engineer", T0);
        repository.upsertAll(List.of(withCountries(base, List.of("US"))));
        repository.upsertAll(List.of(withCountries(job(LYFT, "1", "Engineer", T1), List.of("CA", "US"))));
        assertThat(repository.findAllOpen().get(0).countries()).containsExactly("CA", "US");
    }

    @Test
    void theMigrationBackfillsCountriesFromTheSingleCountry() throws Exception {
        repository.upsertAll(List.of(withCountry(job(LYFT, "1", "A", T0), "US"), job(LYFT, "2", "B", T0)));
        jdbc.getJdbcTemplate().update("UPDATE job SET countries = '{}'");
        String sql = new String(getClass().getResourceAsStream("/db/migration/V4__job_countries.sql").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        jdbc.getJdbcTemplate().update(sql.substring(sql.indexOf("UPDATE job")).replace(";", ""));

        List<Job> open = repository.findAllOpen();
        assertThat(byId(open, "gh-lyft-1").countries()).containsExactly("US");
        assertThat(byId(open, "gh-lyft-2").countries()).isEmpty();
    }

    @Test
    void placesRoundTripInOrderWithNullRegionAndCity() {
        Job base = job(LYFT, "1", "A", T0);
        repository.upsertAll(List.of(withPlaces(base, List.of(new Place("US", "Washington", "Seattle"),
                new Place("CA", null, null), new Place("GB", null, "London"))), withId(base, "2")));

        List<Job> open = repository.findAllOpen();
        assertThat(byId(open, "gh-lyft-1").places()).containsExactly(new Place("US", "Washington", "Seattle"),
                new Place("CA", null, null), new Place("GB", null, "London"));
        assertThat(byId(open, "gh-lyft-2").places()).isEmpty();
    }

    @Test
    void aPlacesOnlyChangeRewritesTheRow() {
        Job base = job(LYFT, "1", "Engineer", T0);
        repository.upsertAll(List.of(withPlaces(base, List.of())));
        repository.upsertAll(List.of(withPlaces(job(LYFT, "1", "Engineer", T1), List.of(new Place("US", "Oregon", "Portland")))));
        assertThat(repository.findAllOpen().get(0).places()).containsExactly(new Place("US", "Oregon", "Portland"));
    }

    @Test
    void theMigrationGivesExistingRowsNoPlaces() throws Exception {
        repository.upsertAll(List.of(job(LYFT, "1", "A", T0)));
        jdbc.getJdbcTemplate().update("ALTER TABLE job DROP COLUMN places");
        String sql = new String(getClass().getResourceAsStream("/db/migration/V5__job_places.sql").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        jdbc.getJdbcTemplate().update(sql.lines().filter(l -> !l.startsWith("--")).collect(java.util.stream.Collectors.joining(" ")));

        assertThat(repository.findAllOpen().get(0).places()).isEmpty();
    }

    private static List<Place> storedPlaces(String json) {
        try {
            return List.of(new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Place[].class));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Job withPlaces(Job j, List<Place> places) {
        return Job.of(j.id(), j.source(), j.sourceJobId(), j.company(), j.title(), j.location(), j.workplace(),
                j.foreignOnly(), j.country(), j.countries(), places, j.postedAt(), j.postedPrecision(), j.url(),
                j.descriptionText(), j.salary(), j.sourceUpdatedAt(), j.firstSeenAt(), j.lastSeenAt(), j.closedAt());
    }

    private static Job withCountries(Job j, List<String> countries) {
        return Job.of(j.id(), j.source(), j.sourceJobId(), j.company(), j.title(), j.location(), j.workplace(),
                j.foreignOnly(), j.country(), countries, j.postedAt(), j.postedPrecision(), j.url(),
                j.descriptionText(), j.salary(), j.sourceUpdatedAt(), j.firstSeenAt(), j.lastSeenAt(), j.closedAt());
    }

    private static Job withId(Job j, String sourceJobId) {
        return Job.of("gh-lyft-" + sourceJobId, j.source(), sourceJobId, j.company(), j.title(), j.location(),
                j.workplace(), j.foreignOnly(), j.country(), j.countries(), j.places(), j.postedAt(), j.postedPrecision(),
                j.url(), j.descriptionText(), j.salary(), j.sourceUpdatedAt(), j.firstSeenAt(), j.lastSeenAt(),
                j.closedAt());
    }

    private static Job withCountry(Job j, String country) {
        return Job.of(j.id(), j.source(), j.sourceJobId(), j.company(), j.title(), j.location(), j.workplace(),
                j.foreignOnly(), country, j.postedAt(), j.postedPrecision(), j.url(), j.descriptionText(),
                j.salary(), j.sourceUpdatedAt(), j.firstSeenAt(), j.lastSeenAt(), j.closedAt());
    }

    @Test
    void salaryRoundTripsIncludingNull() {
        Job none = jobFull(LYFT, "1", "A", "d", POSTED, PostedPrecision.TIMESTAMP, null, null, T0, T0);
        Job some = jobFull(LYFT, "2", "B", "d", POSTED, PostedPrecision.TIMESTAMP,
                Salary.of(123_456, 234_567, "EUR", PayPeriod.YEAR), null, T0, T0);
        repository.upsertAll(List.of(none, some));

        List<Job> open = repository.findAllOpen();
        assertThat(byId(open, "gh-lyft-1").salary()).isNull();
        assertThat(byId(open, "gh-lyft-2").salary()).isEqualTo(Salary.of(123_456, 234_567, "EUR", PayPeriod.YEAR));
        Integer nullCols = jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM job WHERE id = 'gh-lyft-1' AND salary_min IS NULL "
                        + "AND salary_max IS NULL AND salary_currency IS NULL AND salary_period IS NULL", Integer.class);
        assertThat(nullCols).isEqualTo(1);
    }

    @Test
    void microsecondTimestampsAndPostedPrecisionRoundTripExactly() {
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
    void nanosecondInputIsStoredAsARowThatStillRehashesToItsStoredHash() {
        Instant nanos = Instant.parse("2026-12-01T09:00:00.123456789Z");
        repository.upsertAll(List.of(jobFull(LYFT, "1", "A", "d", nanos, PostedPrecision.TIMESTAMP,
                null, nanos, nanos, nanos)));

        Job stored = repository.findAllOpen().get(0);
        Job rebuilt = Job.of(stored.id(), stored.source(), stored.sourceJobId(), stored.company(),
                stored.title(), stored.location(), stored.workplace(), stored.foreignOnly(), stored.country(),
                stored.postedAt(), stored.postedPrecision(), stored.url(), stored.descriptionText(),
                stored.salary(), stored.sourceUpdatedAt(), stored.firstSeenAt(), stored.lastSeenAt(),
                stored.closedAt());
        assertThat(rebuilt.contentHash()).isEqualTo(stored.contentHash());
        assertThat(stored.postedAt()).isEqualTo(Instant.parse("2026-12-01T09:00:00.123456Z"));
    }

    @Test
    void emptyBatchIsANoOp() {
        repository.upsertAll(List.of());
        assertThat(repository.findAllOpen()).isEmpty();
    }

    // ---- markSeen -------------------------------------------------------------------------------

    @Test
    void markSeenAdvancesLastSeenAndReopensWithoutTouchingContent() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0), job(LYFT, "2", "Designer", T0)));
        repository.closeNotSeenSince(LYFT, T1); // both closed
        Job before = openOrClosed("gh-lyft-1");

        repository.markSeen(LYFT, List.of("1"), T2);

        Job after = byId(repository.findAllOpen(), "gh-lyft-1");
        assertThat(after).isEqualTo(Job.of(before.id(), before.source(), before.sourceJobId(), before.company(),
                before.title(), before.location(), before.workplace(), before.foreignOnly(), before.country(),
                before.postedAt(), before.postedPrecision(), before.url(), before.descriptionText(), before.salary(),
                before.sourceUpdatedAt(), before.firstSeenAt(), T2, null));
        assertThat(repository.findAllOpen()).extracting(Job::id).containsExactly("gh-lyft-1"); // 2 stays closed
    }

    private Job openOrClosed(String id) {
        return jdbc.query("SELECT * FROM job WHERE id = :id", Map.of("id", id), (rs, n) -> {
            java.math.BigDecimal min = rs.getBigDecimal("salary_min");
            Salary salary = min == null ? null : new Salary(min, rs.getBigDecimal("salary_max"),
                    rs.getString("salary_currency"), PayPeriod.valueOf(rs.getString("salary_period")));
            return new Job(rs.getString("id"), rs.getString("source"), rs.getString("source_job_id"),
                    rs.getString("company"), rs.getString("title"), rs.getString("location"), rs.getString("workplace"),
                    rs.getBoolean("foreign_only"), rs.getString("country"), List.of((String[]) rs.getArray("countries").getArray()),
                    storedPlaces(rs.getString("places")),
                    rs.getObject("posted_at", java.time.OffsetDateTime.class).toInstant(),
                    PostedPrecision.valueOf(rs.getString("posted_precision")), rs.getString("url"),
                    rs.getString("description_text"), salary,
                    rs.getObject("source_updated_at", java.time.OffsetDateTime.class) == null ? null
                            : rs.getObject("source_updated_at", java.time.OffsetDateTime.class).toInstant(),
                    rs.getString("content_hash"),
                    rs.getObject("first_seen_at", java.time.OffsetDateTime.class).toInstant(),
                    rs.getObject("last_seen_at", java.time.OffsetDateTime.class).toInstant(),
                    rs.getObject("closed_at", java.time.OffsetDateTime.class) == null ? null
                            : rs.getObject("closed_at", java.time.OffsetDateTime.class).toInstant());
        }).get(0);
    }

    @Test
    void markSeenNeverMovesLastSeenBackwards() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T2)));

        repository.markSeen(LYFT, List.of("1"), T0);

        assertThat(repository.findAllOpen().get(0).lastSeenAt()).isEqualTo(T2);
    }

    @Test
    void markSeenIgnoresUnknownIdsAndOtherBoardsAndInsertsNothing() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0), job(FIGMA, "1", "Designer", T0)));

        repository.markSeen(LYFT, List.of("999", "1"), T2);

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM job", Integer.class)).isEqualTo(2);
        assertThat(byId(repository.findAllOpen(), "gh-lyft-1").lastSeenAt()).isEqualTo(T2);
        assertThat(byId(repository.findAllOpen(), "gh-figma-1").lastSeenAt()).as("same id, other board").isEqualTo(T0);
    }

    @Test
    void markSeenHandlesMoreIdsThanOneStatementCarriesAndRepeatedIds() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0), job(LYFT, "2500", "Designer", T0)));
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= 2500; i++) {
            ids.add(String.valueOf(i));
        }
        ids.add("1");

        repository.markSeen(LYFT, ids, T2);

        assertThat(repository.findAllOpen()).extracting(Job::lastSeenAt).containsOnly(T2);
    }

    @Test
    void markSeenWithNoIdsIsANoOp() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0)));

        repository.markSeen(LYFT, List.of(), T2);

        assertThat(repository.findAllOpen().get(0).lastSeenAt()).isEqualTo(T0);
    }

    // ---- findSourceUpdatedAt --------------------------------------------------------------------

    @Test
    void findSourceUpdatedAtIsScopedToTheBoardAndIncludesClosedAndUnstampedPostings() {
        repository.upsertAll(List.of(
                jobFull(LYFT, "1", "A", "d", POSTED, PostedPrecision.TIMESTAMP, null, T1, T0, T0),
                jobFull(LYFT, "2", "B", "d", POSTED, PostedPrecision.TIMESTAMP, null, null, T0, T0),
                jobFull(FIGMA, "1", "C", "d", POSTED, PostedPrecision.TIMESTAMP, null, T2, T0, T0)));
        repository.closeNotSeenSince(LYFT, T1); // closed postings are still known

        Map<String, Instant> stamps = repository.findSourceUpdatedAt(LYFT);

        assertThat(stamps).containsOnlyKeys("1", "2");
        assertThat(stamps.get("1")).isEqualTo(T1);
        assertThat(stamps.get("2")).isNull();
        assertThat(repository.findSourceUpdatedAt("greenhouse:nobody")).isEmpty();
    }

    // ---- job_raw --------------------------------------------------------------------------------

    private String payloadOf(String jobId) {
        return jdbc.getJdbcTemplate().queryForObject("SELECT payload::text FROM job_raw WHERE job_id = ?",
                String.class, jobId);
    }

    private int rawRows() {
        return jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM job_raw", Integer.class);
    }

    @Test
    void rawPayloadIsStoredAndReplacedAndIsSemanticallyTheSameJson() throws Exception {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0)));
        String received = "{ \"b\": [1, 2.50, null],\n  \"a\": {\"x\": \"caf\u00e9 \\u2013 \\n\"} }";

        rawStore.upsertAll(List.of(new JobRawStore.Entry(LYFT, "1", received)), T1);

        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
        assertThat(json.readTree(payloadOf("gh-lyft-1"))).isEqualTo(json.readTree(received));
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT fetched_at FROM job_raw", java.sql.Timestamp.class)
                .toInstant()).isEqualTo(T1);

        rawStore.upsertAll(List.of(new JobRawStore.Entry(LYFT, "1", "{\"v\":2}")), T2);

        assertThat(rawRows()).isEqualTo(1);
        assertThat(json.readTree(payloadOf("gh-lyft-1"))).isEqualTo(json.readTree("{\"v\":2}"));
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT fetched_at FROM job_raw", java.sql.Timestamp.class)
                .toInstant()).isEqualTo(T2);
    }

    @Test
    void rawPayloadsThatCannotOrShouldNotBeStoredAreIgnored() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0), job(LYFT, "2", "B", T0), job(LYFT, "3", "C", T0)));

        rawStore.upsertAll(List.of(
                new JobRawStore.Entry(LYFT, "1", ""),
                new JobRawStore.Entry(LYFT, "2", "   "),
                new JobRawStore.Entry(LYFT, "3", "{\"text\":\"a\\u0000b\"}"), // jsonb cannot hold U+0000
                new JobRawStore.Entry(LYFT, "404", "{\"orphan\":true}"),   // no such posting
                new JobRawStore.Entry(FIGMA, "1", "{\"other\":true}")),     // other board, no such posting
                T1);

        assertThat(rawRows()).isZero();
    }

    @Test
    void aRawPayloadIsKeyedToTheStoredPostingOfItsOwnBoard() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0), job(FIGMA, "1", "Designer", T0)));

        rawStore.upsertAll(List.of(new JobRawStore.Entry(FIGMA, "1", "{\"board\":\"figma\"}")), T1);

        assertThat(rawRows()).isEqualTo(1);
        assertThat(payloadOf("gh-figma-1")).contains("figma");
    }

    @Test
    void rawPayloadsGoWhenTheirPostingGoes() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0)));
        rawStore.upsertAll(List.of(new JobRawStore.Entry(LYFT, "1", "{}")), T1);

        jdbc.getJdbcTemplate().update("DELETE FROM job");

        assertThat(rawRows()).isZero();
    }

    @Test
    void aRawPayloadThatIsNotJsonFailsTheWholeBatchWithoutLeakingIt() {
        repository.upsertAll(List.of(job(LYFT, "1", "Engineer", T0), job(LYFT, "2", "B", T0)));

        assertThatThrownBy(() -> rawStore.upsertAll(List.of(
                new JobRawStore.Entry(LYFT, "1", "{\"fine\":1}"),
                new JobRawStore.Entry(LYFT, "2", "not json SECRET-PAYLOAD")), T1))
                .isInstanceOf(JobPersistenceException.class)
                .hasMessageContaining(LYFT)
                .hasMessageNotContaining("SECRET-PAYLOAD")
                .hasNoCause();

        assertThat(rawRows()).as("atomic").isZero();
    }

    @Test
    void stalePostingsAreThoseWithNoPayloadOrAnOldOne() {
        repository.upsertAll(List.of(job(LYFT, "none", "A", T0), job(LYFT, "old", "B", T0),
                job(LYFT, "fresh", "C", T0), job(FIGMA, "other-board", "D", T0)));
        rawStore.upsertAll(List.of(new JobRawStore.Entry(LYFT, "old", "{}")), T0);
        rawStore.upsertAll(List.of(new JobRawStore.Entry(LYFT, "fresh", "{}")), T2);

        Set<String> stale = rawStore.findStale(LYFT, T1);

        assertThat(stale).containsExactlyInAnyOrder("none", "old");
    }

    // ---- crawl_status ---------------------------------------------------------------------------

    @Test
    void crawlStatusIsEmptyUntilTheFirstCrawlAndThenRoundTrips() {
        assertThat(crawlStatus.find()).isEmpty();

        CrawlStatus status = new CrawlStatus(T1, List.of("lever:spotify", "greenhouse:a,b", "x\"y"));
        crawlStatus.save(status);

        assertThat(crawlStatus.find()).contains(status);
    }

    @Test
    void crawlStatusWithNoFailuresRoundTripsAsAnEmptyList() {
        crawlStatus.save(new CrawlStatus(T0, List.of()));

        assertThat(crawlStatus.find()).contains(new CrawlStatus(T0, List.of()));
    }

    @Test
    void savingAStatusReplacesTheOneBeforeItAndTheTableCanHoldOnlyOne() {
        crawlStatus.save(new CrawlStatus(T0, List.of("a:b")));
        crawlStatus.save(new CrawlStatus(T1, List.of()));

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM crawl_status", Integer.class)).isEqualTo(1);
        assertThat(crawlStatus.find()).contains(new CrawlStatus(T1, List.of()));
        assertThatThrownBy(() -> jdbc.getJdbcTemplate().update(
                "INSERT INTO crawl_status (fetched_at, failed_sources) VALUES (now(), '{}')"))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
    }
}
