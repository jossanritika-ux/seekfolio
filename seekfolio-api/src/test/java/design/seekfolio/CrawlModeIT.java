package design.seekfolio;

import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.TimeUnit;

import design.seekfolio.ingest.CrawlRunner;
import design.seekfolio.ingest.CrawlScheduler;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.adapters.StubHttp;
import design.seekfolio.jobs.JdbcCrawlLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Crawl mode as the JVM runs it: the real application, started the way {@code main} starts it, with
 * only outbound HTTP faked. One board answers, the other is down. Nothing here reaches the internet.
 */
@Testcontainers
class CrawlModeIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String LIST = "https://boards-api.greenhouse.io/v1/boards/acme/jobs";
    private static final String DETAIL = LIST + "/1?pay_transparency=true";
    private static final String LEVER = "https://api.lever.co/v0/postings/beta?mode=json";

    /** The one stub every run in this class shares; each test clears it first. */
    private static final StubHttp[] HTTP = new StubHttp[1];

    @TestConfiguration
    static class FakeHttp {
        @Bean
        @Primary
        PoliteHttpClient politeHttpClient() {
            return new PoliteHttpClient() {
                @Override
                public Reply get(String url, ResponseKind kind) {
                    return HTTP[0].get(url, kind);
                }

                @Override
                public Reply post(String url, String jsonBody, ResponseKind kind) {
                    return HTTP[0].post(url, jsonBody, kind);
                }
            };
        }
    }

    private JdbcTemplate jdbc;

    @BeforeEach
    void freshDatabaseAndBoards() throws Exception {
        awaitConnectable();
        HTTP[0] = StubHttp.empty()
                .serve(LIST, "{\"jobs\":[{\"id\":\"1\",\"title\":\"Product Designer\","
                        + "\"updated_at\":\"2026-11-01T00:00:00Z\",\"first_published\":\"2026-11-01T00:00:00Z\"}]}")
                .serve(DETAIL, "{\"id\":1,\"title\":\"Product Designer\","
                        + "\"absolute_url\":\"https://boards.greenhouse.io/acme/jobs/1\","
                        + "\"location\":{\"name\":\"Remote\"},\"content\":\"<p>Design things.</p>\","
                        + "\"first_published\":\"2026-11-01T00:00:00Z\",\"updated_at\":\"2026-11-01T00:00:00Z\"}")
                .fail(LEVER, 503);
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT to_regclass('job') IS NOT NULL", Boolean.class))) {
            jdbc.update("DELETE FROM job");
            jdbc.update("DELETE FROM crawl_status");
            jdbc.update("DELETE FROM crawl_board_success");
        }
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

    private static String[] arguments(String url, String... more) {
        List<String> args = new java.util.ArrayList<>(List.of(
                "--seekfolio.mode=crawl",
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.datasource.hikari.connection-timeout=1000",
                "--seekfolio.ingest.schedule.stagger=PT0S",
                // On, to prove crawl mode does not start the timer: a second crawl would show in the stub.
                "--seekfolio.ingest.schedule.enabled=true",
                "--seekfolio.ingest.schedule.initial-delay=PT0S",
                "--seekfolio.ingest.boards[0].provider=greenhouse",
                "--seekfolio.ingest.boards[0].token=acme",
                "--seekfolio.ingest.boards[0].company=Acme",
                "--seekfolio.ingest.boards[1].provider=lever",
                "--seekfolio.ingest.boards[1].token=beta",
                "--seekfolio.ingest.boards[1].company=BetaCo"));
        args.addAll(List.of(more));
        return args.toArray(String[]::new);
    }

    private static SpringApplication crawlApplication() {
        SpringApplication application = SeekfolioApiApplication.application();
        application.addPrimarySources(List.of(FakeHttp.class));
        return application;
    }

    @Test
    void crawlModeCrawlsOnceWithNoWebServerAndExitsZeroEvenThoughABoardFailed() throws Exception {
        try (ConfigurableApplicationContext context = crawlApplication().run(arguments(POSTGRES.getJdbcUrl()))) {
            assertThat(context).as("no web server in crawl mode").isNotInstanceOf(WebApplicationContext.class);
            assertThat(context.getBeansOfType(CrawlRunner.class)).hasSize(1);
            assertThat(context.getBeansOfType(CrawlScheduler.class)).as("no in-app timer in crawl mode").isEmpty();
            assertThat(context.getBeansOfType(design.seekfolio.ingest.CrawlRequestWorker.class))
                    .as("the request worker never starts in one-shot crawl mode").isEmpty();
            assertThat(context.getBeansOfType(design.seekfolio.ingest.CrawlWorkerRunner.class)).isEmpty();
            assertThat(SpringApplication.exit(context)).as("the exit code main passes to System.exit").isZero();
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM job", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT failed_sources[1] FROM crawl_status", String.class))
                .isEqualTo("lever:beta");
        assertThat(HTTP[0].requests().stream().filter(LIST::equals).count()).as("exactly one crawl").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory'", Integer.class))
                .as("the crawl lock is released").isZero();
    }

    @Test
    void crawlModeSkipsAndExitsZeroWhileAnotherCrawlHoldsTheLock() throws Exception {
        // Another process mid-crawl: the same advisory lock, held on a connection of its own.
        try (Connection holder = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement statement = holder.createStatement()) {
            // Flyway has to have run before the holder can take the lock without blocking it; the lock
            // needs no table, so take it now and let the application migrate around it.
            statement.execute("SELECT pg_advisory_lock(" + JdbcCrawlLock.KEY + ")");

            try (ConfigurableApplicationContext context = crawlApplication().run(arguments(POSTGRES.getJdbcUrl()))) {
                assertThat(SpringApplication.exit(context)).isZero();
            }
            assertThat(HTTP[0].requests()).as("a skipped crawl asks no board for anything").isEmpty();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM job", Integer.class)).isZero();
        }
    }

    @Test
    void crawlModeFailsTheRunWhenTheDatabaseCannotBeReached() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        assertThatThrownBy(() -> crawlApplication().run(arguments("jdbc:postgresql://localhost:" + closedPort + "/x")))
                .as("a run that throws leaves the JVM with a non-zero exit code")
                .isInstanceOf(RuntimeException.class);
        assertThat(HTTP[0].requests()).isEmpty();
    }
}
