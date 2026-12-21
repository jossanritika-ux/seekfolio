package design.seekfolio;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.CrawlScheduler;
import design.seekfolio.ingest.Normalizer;
import design.seekfolio.ingest.PlacesRederiver;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.ingest.RederiveRunner;
import design.seekfolio.ingest.adapters.RawFixtures;
import design.seekfolio.ingest.adapters.StubHttp;
import design.seekfolio.ingest.adapters.WorkdayAdapter;
import design.seekfolio.jobs.JdbcJobRawStore;
import design.seekfolio.jobs.JdbcJobRepository;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobRawStore;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Re-derive mode as the JVM runs it: the real application against a real PostgreSQL, with stored
 * postings and their raw payloads made from the recorded fixtures (Greenhouse, Ashby, Lever, Workday),
 * {@code countries} and {@code places} blanked as the postings crawled before those columns were.
 * The HTTP client is replaced by one that fails the test if it is ever used.
 */
@Testcontainers
class RederiveModeIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Board SALESFORCE = new Board("workday", "salesforce", "Salesforce",
            new Board.Workday("salesforce.wd12", "salesforce", "External_Career_Site"));
    private static final String KEPT_PLACES = "[{\"country\":\"FR\",\"region\":null,\"city\":null}]";

    private static int httpCalls;

    @TestConfiguration
    static class ThrowingHttp {
        @Bean
        @Primary
        PoliteHttpClient politeHttpClient() {
            return new PoliteHttpClient() {
                @Override
                public Reply get(String url, ResponseKind kind) {
                    httpCalls++;
                    throw new AssertionError("rederive mode must not use the network");
                }

                @Override
                public Reply post(String url, String jsonBody, ResponseKind kind) {
                    httpCalls++;
                    throw new AssertionError("rederive mode must not use the network");
                }
            };
        }
    }

    private JdbcTemplate jdbc;
    private String unparsableId;

    @BeforeEach
    void storedPostingsWithoutCountriesAndPlaces() throws Exception {
        httpCalls = 0;
        awaitConnectable();
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM job");

        Clock clock = RawFixtures.CLOCK;
        var named = new NamedParameterJdbcTemplate(dataSource);
        var repository = new JdbcJobRepository(named, clock);
        var rawStore = new JdbcJobRawStore(named);
        Normalizer normalizer = new Normalizer(clock);

        List<RawPosting> postings = new java.util.ArrayList<>();
        for (String name : List.of("greenhouse-figma", "ashby-linear", "lever-palantir")) {
            postings.addAll(RawFixtures.fetch(name).postings());
        }
        postings.addAll(new WorkdayAdapter(StubHttp.fixtures()).fetch(SALESFORCE, RawFixtures.NOTHING_KNOWN).postings());
        List<Job> jobs = postings.stream().map(normalizer::normalize).flatMap(java.util.Optional::stream).toList();
        repository.upsertAll(jobs);
        rawStore.upsertAll(postings.stream()
                .map(p -> new JobRawStore.Entry(p.source(), p.sourceJobId(), p.rawPayload())).toList(), clock.instant());
        jdbc.update("UPDATE job SET countries = '{}', places = '[]'");

        // One posting whose kept payload cannot be read: it must keep what it has and be counted.
        unparsableId = jobs.get(jobs.size() - 1).id();
        jdbc.update("UPDATE job_raw SET payload = '{\"nothing\":\"usable\"}' WHERE job_id = ?", unparsableId);
        jdbc.update("UPDATE job SET countries = '{FR}', places = CAST(? AS jsonb) WHERE id = ?", KEPT_PLACES, unparsableId);
    }

    private static void awaitConnectable() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (true) {
            try (Connection ignored = DriverManager.getConnection(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
                return;
            } catch (SQLException e) {
                if (System.nanoTime() > deadline) {
                    throw e;
                }
                Thread.sleep(250);
            }
        }
    }

    private PlacesRederiver.Result rederive() {
        SpringApplication application = SeekfolioApiApplication.application();
        application.addPrimarySources(List.of(ThrowingHttp.class));
        try (ConfigurableApplicationContext context = application.run(
                "--seekfolio.mode=rederive",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                // On, to prove rederive mode does not start the timer.
                "--seekfolio.ingest.schedule.enabled=true",
                "--seekfolio.ingest.schedule.initial-delay=PT0S")) {
            assertThat(context).as("no web server").isNotInstanceOf(WebApplicationContext.class);
            assertThat(context.getBeansOfType(RederiveRunner.class)).hasSize(1);
            assertThat(context.getBeansOfType(CrawlScheduler.class)).as("no in-app timer").isEmpty();
            PlacesRederiver.Result result = context.getBean(RederiveRunner.class).result();
            assertThat(SpringApplication.exit(context)).isZero();
            return result;
        }
    }

    /** Every column but countries and places, per job id, as JSON text. */
    private Map<String, String> everythingElse() {
        Map<String, String> rows = new java.util.TreeMap<>();
        jdbc.query("SELECT id, (to_jsonb(job) - 'countries' - 'places')::text AS rest FROM job",
                rs -> {
                    rows.put(rs.getString("id"), rs.getString("rest"));
                });
        return rows;
    }

    private int blank() {
        return jdbc.queryForObject("SELECT count(*) FROM job WHERE countries = '{}' AND places = '[]'::jsonb", Integer.class);
    }

    @Test
    void fillsCountriesAndPlacesChangesNothingElseAndASecondRunChangesNothing() {
        Map<String, String> before = everythingElse();
        int total = before.size();
        assertThat(total).isGreaterThan(10);
        assertThat(blank()).isEqualTo(total - 1);

        rederive();

        assertThat(everythingElse()).as("title, text, urls, status, dates, hash: all untouched").isEqualTo(before);
        assertThat(blank()).as("only the jobs whose location names no place stay blank").isLessThan(total / 2);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM job WHERE source LIKE 'greenhouse:%' AND 'US' = ANY(countries)", Integer.class))
                .isPositive();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM job WHERE source LIKE 'workday:%' AND jsonb_array_length(places) > 0",
                Integer.class)).isPositive();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM job WHERE source LIKE 'ashby:%' AND jsonb_array_length(places) > 0",
                Integer.class)).isPositive();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM job WHERE source LIKE 'lever:%' AND jsonb_array_length(places) > 0",
                Integer.class)).isPositive();

        Map<String, String> filled = new java.util.TreeMap<>();
        jdbc.query("SELECT id, countries::text || places::text AS cp FROM job", rs -> {
            filled.put(rs.getString("id"), rs.getString("cp"));
        });
        rederive();
        Map<String, String> again = new java.util.TreeMap<>();
        jdbc.query("SELECT id, countries::text || places::text AS cp FROM job", rs -> {
            again.put(rs.getString("id"), rs.getString("cp"));
        });
        assertThat(again).as("idempotent").isEqualTo(filled);
        assertThat(everythingElse()).isEqualTo(before);
    }

    @Test
    void countsUpdatedUnchangedAndUnparsableAndLeavesAnUnreadablePayloadsJobAlone() {
        int total = everythingElse().size();

        PlacesRederiver.Result first = rederive();
        PlacesRederiver.Result second = rederive();

        assertThat(first.unparsable()).isEqualTo(1);
        assertThat(first.updated() + first.unchanged() + first.unparsable()).isEqualTo(total);
        assertThat(first.updated()).isPositive();
        assertThat(second.updated()).as("a second run changes nothing").isZero();
        assertThat(second.unparsable()).isEqualTo(1);
        assertThat(second.unchanged()).isEqualTo(total - 1);
        assertThat(jdbc.queryForObject("SELECT countries::text FROM job WHERE id = ?", String.class, unparsableId))
                .isEqualTo("{FR}");
        assertThat(jdbc.queryForObject("SELECT places::text FROM job WHERE id = ?", String.class, unparsableId))
                .isEqualTo("[{\"city\": null, \"region\": null, \"country\": \"FR\"}]");
    }

    @Test
    void neverTouchesTheNetworkAndCannotReachAClient() {
        rederive();

        assertThat(httpCalls).isZero();
        assertThat(List.of(PlacesRederiver.class.getConstructors()[0].getParameterTypes()))
                .as("the re-deriver is given a store and a normalizer, no HTTP client and no adapter")
                .containsExactly(design.seekfolio.jobs.JobPlacesStore.class, Normalizer.class);
    }
}
