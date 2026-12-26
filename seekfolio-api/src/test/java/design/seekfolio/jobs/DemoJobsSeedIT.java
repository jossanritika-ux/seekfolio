package design.seekfolio.jobs;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.StreamUtils;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The hosted demo's fictional seed, {@code db/demo/demo-jobs.sql}, against a real PostgreSQL
 * migrated by the real Flyway scripts. The app cannot tell a seeded row from a crawled one, so
 * what is asserted here is what the pages actually depend on: the rows land, a second load is a
 * no-op, every row is open, each row's stored {@code content_hash} is the one
 * {@link Job#contentHashOf} would compute (so a later real crawl compares hashes sanely), and the
 * facets behind the Country / State / City and workplace filters have something to show.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class DemoJobsSeedIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String SEED = "db/demo/demo-jobs.sql";

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @Autowired
    private JobRepository jobs;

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

    /** Runs the seed the way {@code psql -f} does: the whole file, transaction and all. */
    private void loadSeed() {
        jdbc.getJdbcTemplate().execute(seedSql());
    }

    private static String seedSql() {
        return sql(SEED);
    }

    private static String sql(String file) {
        try (var in = new ClassPathResource(file).getInputStream()) {
            return StreamUtils.copyToString(in, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("could not read " + file, e);
        }
    }

    private int count(String where) {
        return jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM job WHERE " + where, Integer.class);
    }

    @Test
    void loadsAboutTwentyOpenPostings() {
        loadSeed();

        assertThat(count("true")).isBetween(18, 22);
        assertThat(count("closed_at IS NULL")).isEqualTo(count("true"));
        assertThat(jobs.findAllOpen()).hasSize(count("true"));
    }

    @Test
    void secondLoadAddsNothing() {
        loadSeed();
        int first = count("true");

        loadSeed();

        assertThat(count("true")).isEqualTo(first);
    }

    @Test
    void idsKeepTheShapeIngestionUsesAndAgreeWithTheirSource() {
        loadSeed();

        List<Job> open = jobs.findAllOpen();
        assertThat(open).allSatisfy(job -> {
            String provider = switch (job.id().substring(0, 3)) {
                case "gh-" -> "greenhouse";
                case "as-" -> "ashby";
                case "lv-" -> "lever";
                default -> throw new AssertionError("unknown id prefix: " + job.id());
            };
            String token = job.source().substring(job.source().indexOf(':') + 1);
            assertThat(job.source()).isEqualTo(provider + ":" + token);
            assertThat(job.id()).isEqualTo(job.id().substring(0, 3) + token + "-" + job.sourceJobId());
        });
        assertThat(open.stream().map(job -> job.id().substring(0, 3)).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder("gh-", "as-", "lv-");
    }

    /** The SQL computes content_hash itself; if its recipe drifted from Java, a real crawl would churn. */
    @Test
    void everyRowRehashesToItsStoredContentHash() {
        loadSeed();

        assertThat(jobs.findAllOpen()).allSatisfy(job -> assertThat(job.contentHash()).isEqualTo(
                Job.contentHashOf(job.company(), job.title(), job.location(), job.workplace(),
                        job.foreignOnly(), job.country(), job.countries(), job.places(),
                        job.postedAt(), job.postedPrecision(), job.url(), job.descriptionText(),
                        job.salary())));
    }

    @Test
    void threePostingsLandInsideTheLastTwentyFourHours() {
        loadSeed();

        Instant dayAgo = Instant.now().minus(Duration.ofHours(24));
        List<Job> fresh = jobs.findAllOpen().stream().filter(job -> job.postedAt().isAfter(dayAgo)).toList();

        assertThat(fresh).hasSizeGreaterThanOrEqualTo(3);
        // live.js drops a date-only posting from a 24-hour window, and the default title filter is
        // Product Designer / UX Designer, so the fresh rows have to clear both bars.
        assertThat(fresh).allSatisfy(job -> {
            assertThat(job.postedPrecision()).isEqualTo(PostedPrecision.TIMESTAMP);
            assertThat(job.title().toLowerCase()).contains("product designer");
        });
        // The rest spread over the last ten days, nothing in the future.
        assertThat(jobs.findAllOpen()).allSatisfy(job -> {
            assertThat(job.postedAt()).isBefore(Instant.now().plus(Duration.ofMinutes(1)));
            assertThat(job.postedAt()).isAfter(Instant.now().minus(Duration.ofDays(11)));
        });
    }

    @Test
    void theFacetsBehindTheFiltersAreNotTrivial() {
        loadSeed();

        List<Job> open = jobs.findAllOpen();

        Set<String> countries = open.stream().flatMap(job -> job.countries().stream()).collect(Collectors.toSet());
        assertThat(countries).contains("US", "CA").hasSizeGreaterThan(1);
        // At least one posting names no single country, so the Country filter has an "any" case.
        assertThat(open).anySatisfy(job -> assertThat(job.country()).isNull());

        Set<String> regions = open.stream().flatMap(job -> job.places().stream())
                .map(Place::region).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        assertThat(regions).hasSizeGreaterThanOrEqualTo(8).contains("Washington", "Ontario");

        Set<String> cities = open.stream().flatMap(job -> job.places().stream())
                .map(Place::city).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        assertThat(cities).hasSizeGreaterThanOrEqualTo(10).contains("Seattle", "Toronto", "Vancouver");

        assertThat(open.stream().map(Job::workplace).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder("Remote", "Hybrid", "On-site");

        assertThat(open.stream().map(Job::company).collect(Collectors.toSet())).hasSizeGreaterThanOrEqualTo(12);
        assertThat(open.stream().map(Job::title).collect(Collectors.toSet())).hasSizeGreaterThanOrEqualTo(6);
    }

    @Test
    void payCoversSeveralCurrenciesAndPeriodsAndSomePostingsStateNone() {
        loadSeed();

        List<Job> open = jobs.findAllOpen();
        List<Salary> paid = open.stream().map(Job::salary).filter(java.util.Objects::nonNull).toList();

        assertThat(paid.stream().map(Salary::currency).collect(Collectors.toSet())).contains("USD", "CAD");
        assertThat(paid.stream().map(Salary::period).collect(Collectors.toSet()))
                .contains(PayPeriod.YEAR, PayPeriod.HOUR);
        assertThat(open.stream().filter(job -> job.salary() == null)).hasSizeGreaterThanOrEqualTo(2);
        assertThat(paid).allSatisfy(pay -> assertThat(pay.max()).isGreaterThanOrEqualTo(pay.min()));
    }

    /** The resume-tailoring and fit features read the posting text; a one-line description breaks them. */
    @Test
    void descriptionsCarryTheSignalsTheAppDerives() {
        loadSeed();

        List<Job> open = jobs.findAllOpen();
        assertThat(open).allSatisfy(job -> {
            assertThat(job.descriptionText()).hasSizeGreaterThan(600);
            assertThat(job.descriptionText()).contains("\n\n");
            JobSignals signals = JobSignals.of(job.descriptionText());
            assertThat(signals.yearsRequired()).as("years in %s", job.id()).isNotNull();
            assertThat(signals.skills()).as("skills in %s", job.id()).hasSizeGreaterThanOrEqualTo(3);
        });

        List<String> sponsorship = open.stream().map(job -> JobSignals.of(job.descriptionText()).sponsorship())
                .distinct().toList();
        assertThat(sponsorship).contains("yes", "no", (String) null);
    }

    /** The links are visibly fictional: .example is reserved by IANA and never resolves. */
    @Test
    void everyLinkPointsAtTheReservedExampleTld() {
        loadSeed();

        assertThat(jobs.findAllOpen()).allSatisfy(job ->
                assertThat(job.url()).matches("^https://jobs\\.[a-z]+\\.example/.+"));
    }

    @Test
    void engineerPostingsLoadOnceAlongsideTheDesignOnes() {
        loadSeed();
        int design = count("true");
        String engineers = sql("db/demo/demo-engineer-jobs.sql");

        jdbc.getJdbcTemplate().execute(engineers);
        jdbc.getJdbcTemplate().execute(engineers);

        assertThat(count("true")).isEqualTo(design + 8);
        // What the "Software Engineer" fit rule matches in live.js.
        assertThat(count("title ~* 'software.*\\y(engineer|developer)\\y'")).isEqualTo(8);
        assertThat(jobs.findAllOpen()).allSatisfy(job -> {
            assertThat(job.url()).matches("^https://jobs\\.[a-z]+\\.example/.+");
            assertThat(job.contentHash()).isEqualTo(Job.contentHashOf(job.company(), job.title(), job.location(),
                    job.workplace(), job.foreignOnly(), job.country(), job.countries(), job.places(),
                    job.postedAt(), job.postedPrecision(), job.url(), job.descriptionText(), job.salary()));
        });
    }
}
