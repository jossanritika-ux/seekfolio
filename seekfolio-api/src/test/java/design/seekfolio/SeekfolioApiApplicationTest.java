package design.seekfolio;

import java.util.List;

import design.seekfolio.jobs.JdbcJobRepository;
import design.seekfolio.jobs.JobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The "test" profile is an overlay: the production {@code application.yml} still
 * loads and {@code application-test.yml} only disables Flyway. That matters —
 * the assertions below are what stop someone breaking the real configuration
 * while {@code make check} stays green.
 */
@SpringBootTest(properties = {
        // Pin the SEEKFOLIO_DB_* inputs to values no default could produce. That is
        // what makes the datasource assertions below prove each placeholder is
        // spelled correctly and actually consumed: with the defaults alone a typo
        // such as SEEKFOLIO_DB_HOS still yields a valid-looking URL. It also makes
        // the test independent of whatever sits in the developer's .env.
        "SEEKFOLIO_DB_HOST=dbhost.test",
        "SEEKFOLIO_DB_PORT=6543",
        "SEEKFOLIO_DB_NAME=testdb",
        "SEEKFOLIO_DB_USER=testuser",
        "SEEKFOLIO_DB_PASSWORD=testpassword"
})
@ActiveProfiles("test")
class SeekfolioApiApplicationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private List<JobRepository> jobRepositories;

    @Test
    void contextLoads() {
    }

    @Test
    void contextExposesExactlyOneJobRepositoryBackedByJdbc() {
        // Nothing else injects JobRepository yet, so without this a lost
        // @Repository or an unbuildable constructor would leave contextLoads green.
        assertThat(jobRepositories).singleElement().isInstanceOf(JdbcJobRepository.class);
    }

    @Autowired
    private org.springframework.context.ApplicationContext context;

    @Test
    void theCrawlIsWiredToTheRealStoresAndTheOnePoliteClient() {
        assertThat(context.getBeansOfType(design.seekfolio.ingest.PoliteHttpClient.class).values())
                .singleElement().isInstanceOf(design.seekfolio.ingest.DefaultPoliteHttpClient.class);
        assertThat(context.getBean(design.seekfolio.ingest.CrawlService.class)).isNotNull();
        assertThat(context.getBeansOfType(design.seekfolio.ingest.SourceAdapter.class).values())
                .extracting(design.seekfolio.ingest.SourceAdapter::provider)
                .containsExactlyInAnyOrder("greenhouse", "ashby", "lever", "workday");
        assertThat(context.getBean(design.seekfolio.jobs.JobRawStore.class))
                .isInstanceOf(design.seekfolio.jobs.JdbcJobRawStore.class);
        assertThat(context.getBean(design.seekfolio.jobs.CrawlStatusRepository.class))
                .isInstanceOf(design.seekfolio.jobs.JdbcCrawlStatusRepository.class);
    }

    @Test
    void nothingCrawlsByDefault() {
        assertThat(context.getBeansOfType(design.seekfolio.ingest.CrawlScheduler.class)).isEmpty();
    }

    @Test
    void serveModeIsTheDefaultAndStaysAWebApplicationWithNoCrawlRunner() {
        assertThat(environment.getProperty("seekfolio.mode")).isEqualTo("serve");
        assertThat(context).isInstanceOf(org.springframework.web.context.WebApplicationContext.class);
        assertThat(context.getBeansOfType(design.seekfolio.ingest.CrawlRunner.class)).isEmpty();
        assertThat(context.getBean(design.seekfolio.jobs.CrawlLock.class))
                .isInstanceOf(design.seekfolio.jobs.JdbcCrawlLock.class);
    }

    @Test
    void servesOnPort8081() {
        assertThat(environment.getProperty("server.port")).isEqualTo("8081");
    }

    @Test
    void datasourcePlaceholdersResolveFromSeekfolioDbEnvVars() {
        // Exact, not merely well-formed. Every one of the pinned values below has
        // to appear, which fails if a placeholder in application.yml is misspelled
        // and silently falls back to its default.
        assertThat(environment.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://dbhost.test:6543/testdb");
        assertThat(environment.getProperty("spring.datasource.username"))
                .isEqualTo("testuser");
        assertThat(environment.getProperty("spring.datasource.password"))
                .isEqualTo("testpassword");
        assertThat(environment.getProperty("spring.datasource.driver-class-name"))
                .isEqualTo("org.postgresql.Driver");
    }

    @Test
    void flywayReadsMigrationsFromTheConventionalLocation() {
        assertThat(environment.getProperty("spring.flyway.locations"))
                .isEqualTo("classpath:db/migration");
    }

    @Test
    void flywayIsDisabledOnlyByTheTestProfile() {
        // Guards the overlay itself: if application-test.yml stopped being
        // applied, the context would try to migrate a database that is not there.
        assertThat(environment.getProperty("spring.flyway.enabled")).isEqualTo("false");
    }
}
