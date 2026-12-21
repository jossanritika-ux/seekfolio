package design.seekfolio;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import design.seekfolio.ingest.CrawlRequestWorker;
import design.seekfolio.ingest.CrawlRunner;
import design.seekfolio.ingest.CrawlScheduler;
import design.seekfolio.ingest.CrawlWorkerRunner;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.adapters.StubHttp;
import design.seekfolio.shared.CrawlRequests;
import design.seekfolio.shared.CrawlRequests.Demand;
import design.seekfolio.shared.EmergencyFetch.Place;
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

/**
 * Crawl-worker mode as the JVM runs it: the real application started the way {@code main} starts it, with
 * only outbound HTTP faked. No web server, no one-shot crawl and no in-app timer, and a queued request is
 * taken up and finished by the polling worker.
 */
@Testcontainers
class CrawlWorkerModeIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String LIST = "https://boards-api.greenhouse.io/v1/boards/acme/jobs";
    private static final String DETAIL = LIST + "/1?pay_transparency=true";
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

    @Test
    void theWorkerHasNoWebServerNoOneShotCrawlAndNoTimerAndFinishesAQueuedRequest() throws Exception {
        awaitConnectable();
        HTTP[0] = StubHttp.empty()
                .serve(LIST, "{\"jobs\":[{\"id\":\"1\",\"title\":\"Product Designer\","
                        + "\"updated_at\":\"2026-12-01T00:00:00Z\",\"first_published\":\"2026-12-01T00:00:00Z\"}]}")
                .serve(DETAIL, "{\"id\":1,\"title\":\"Product Designer\","
                        + "\"absolute_url\":\"https://boards.greenhouse.io/acme/jobs/1\","
                        + "\"location\":{\"name\":\"Remote\"},\"content\":\"<p>Design things.</p>\","
                        + "\"first_published\":\"2026-12-01T00:00:00Z\",\"updated_at\":\"2026-12-01T00:00:00Z\"}");
        List<String> args = new ArrayList<>(List.of(
                "--seekfolio.mode=crawl-worker",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--seekfolio.crawl.emergency.poll-initial-delay=PT0S",
                "--seekfolio.crawl.emergency.poll-interval=PT0.2S",
                // On, to prove the worker does not start the timer: a normal crawl would read the list at once.
                "--seekfolio.ingest.schedule.enabled=true",
                "--seekfolio.ingest.schedule.initial-delay=PT0S",
                "--seekfolio.ingest.schedule.stagger=PT0S",
                "--seekfolio.ingest.boards[0].provider=greenhouse",
                "--seekfolio.ingest.boards[0].token=acme",
                "--seekfolio.ingest.boards[0].company=Acme"));
        SpringApplication application = SeekfolioApiApplication.application();
        application.addPrimarySources(List.of(FakeHttp.class));

        try (ConfigurableApplicationContext context = application.run(args.toArray(String[]::new))) {
            assertThat(context).as("no web server in crawl-worker mode").isNotInstanceOf(WebApplicationContext.class);
            assertThat(context.getBeansOfType(CrawlRequestWorker.class)).hasSize(1);
            assertThat(context.getBeansOfType(CrawlWorkerRunner.class)).hasSize(1);
            assertThat(context.getBeansOfType(CrawlRunner.class)).as("no one-shot crawl").isEmpty();
            assertThat(context.getBeansOfType(CrawlScheduler.class)).as("no in-app timer").isEmpty();
            assertThat(HTTP[0].requests()).as("nothing is fetched until a request is queued").isEmpty();

            JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
            jdbc.update("UPDATE board SET status = 'ACTIVE', open_jobs = 5, countries = '{US}', families = '{design}'");
            UUID user = UUID.randomUUID();
            jdbc.update("INSERT INTO users (id, email) VALUES (?, 'ann@example.com')", user);
            context.getBean(CrawlRequests.class).enqueue(user,
                    new Demand(java.util.Set.of("Product Designer"), List.of(new Place("US", null, null))));

            String status = "QUEUED";
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (!"DONE".equals(status) && System.nanoTime() < deadline) {
                Thread.sleep(200);
                status = jdbc.queryForObject("SELECT status FROM crawl_request", String.class);
            }

            assertThat(status).isEqualTo("DONE");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM job", Integer.class)).isEqualTo(1);
            assertThat(HTTP[0].requests().stream().filter(LIST::equals).count()).as("one board read, once").isEqualTo(1);
        }
    }
}
