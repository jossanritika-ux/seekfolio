package design.seekfolio;

import java.util.Properties;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the {@code SEEKFOLIO_DB_*} defaults baked into {@code application.yml}.
 *
 * <p>These are part of the fresh-machine contract — they are what lets the API
 * start with no {@code .env} at all, and they are published in README section 2.
 * Nothing else enforces them: {@link SeekfolioApiApplicationTest} pins the
 * environment variables to prove the placeholders are wired up, and integration
 * tests override the datasource with Testcontainers, so a typo in a default
 * would otherwise surface only on someone else's machine.
 *
 * <p>Deliberately no Spring context. The resolver below is fed only the YAML, so
 * real environment variables cannot leak in and mask a wrong default — which a
 * {@code @SpringBootTest} could not guarantee.
 */
class ApplicationDefaultsTest {

    private static PropertySourcesPropertyResolver resolver;

    @BeforeAll
    static void loadProductionYaml() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        yaml.afterPropertiesSet();

        Properties properties = yaml.getObject();
        assertThat(properties)
                .as("application.yml must be on the test classpath")
                .isNotNull();

        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new PropertiesPropertySource("application.yml", properties));
        resolver = new PropertySourcesPropertyResolver(sources);
    }

    @Test
    void datasourceDefaultsMatchTheDocumentedLocalSetup() {
        assertThat(resolver.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://localhost:5432/seekfolio");
        assertThat(resolver.getProperty("spring.datasource.username"))
                .isEqualTo("seekfolio");
        assertThat(resolver.getProperty("spring.datasource.password"))
                .as("no password by default — local development only")
                .isEmpty();
    }

    @Test
    void flywayRunsAtStartupInProduction() {
        assertThat(resolver.getProperty("spring.flyway.enabled"))
                .as("spec §8a: migrations run at startup — the test profile disables this, "
                        + "so nothing else covers the production value")
                .isEqualTo("true");
    }

    @Test
    void hunterLookupsAreOffByDefaultAndTheKeyComesFromTheEnvironment() {
        assertThat(resolver.getProperty("seekfolio.contacts.enabled"))
                .as("every Hunter search spends a credit: the feature ships disabled")
                .isEqualTo("false");
        assertThat(resolver.getProperty("seekfolio.contacts.hunter-api-key"))
                .as("the key is read from HUNTER_API_KEY and has no default")
                .isEmpty();
    }

    @Test
    void readApiTrustsOnlyTheConnectionAndOneCorsOrigin() {
        assertThat(resolver.getProperty("seekfolio.api.trust-forwarded"))
                .as("X-Forwarded-For is spoofable: it is read only when the owner says a proxy sets it")
                .isEqualTo("false");
        assertThat(resolver.getProperty("seekfolio.api.client-address-header"))
                .as("the secret-guarded client address header is off until a deployment configures it")
                .isEmpty();
        assertThat(resolver.getProperty("seekfolio.api.client-address-secret"))
                .as("no default secret: an empty secret switches the guarded header off")
                .isEmpty();
        assertThat(resolver.getProperty("seekfolio.api.cors-origin")).isEqualTo("http://localhost:8080");
        assertThat(resolver.getProperty("seekfolio.api.rate-limit.burst")).isEqualTo("30");
        assertThat(resolver.getProperty("seekfolio.api.rate-limit.requests-per-minute")).isEqualTo("60");
    }

    @Test
    void serverPortIsFixedAt8081() {
        assertThat(resolver.getProperty("server.port")).isEqualTo("8081");
    }

    @Test
    void theApplicationServesByDefaultAndTheCrawlIntervalIsSixHours() {
        assertThat(resolver.getProperty("seekfolio.mode"))
                .as("crawl mode is opt-in: the default run is the web API")
                .isEqualTo("serve");
        assertThat(resolver.getProperty("seekfolio.ingest.schedule.enabled"))
                .as("the in-app timer stays off; production uses an external scheduler")
                .isEqualTo("false");
        assertThat(resolver.getProperty("seekfolio.ingest.schedule.interval")).isEqualTo("PT6H");
    }
}
