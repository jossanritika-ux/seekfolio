package design.seekfolio;

import design.seekfolio.jobs.ApiProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code prod} profile (application-prod.yml). No database and no web server: the runner loads the
 * real configuration files, binds {@link ApiProperties} and scans the jobs package for the guard only.
 */
class ProdProfileTest {

    @Configuration
    @EnableConfigurationProperties(ApiProperties.class)
    @ComponentScan(basePackages = "design.seekfolio.jobs", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*ProdApiGuard"))
    static class Minimal {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Minimal.class)
            .withPropertyValues("spring.profiles.active=prod");

    @Test
    void bindsTheProductionValuesWhenTheOriginIsSet() {
        runner.withPropertyValues("SEEKFOLIO_API_CORS_ORIGIN=https://seekfolio.org").run(context -> {
            assertThat(context).hasNotFailed();
            ApiProperties api = context.getBean(ApiProperties.class);
            assertThat(api.corsOrigin()).isEqualTo("https://seekfolio.org");
            assertThat(api.trustForwarded()).isTrue();
            assertThat(api.rateLimit().burst()).isEqualTo(20);
            assertThat(api.rateLimit().requestsPerMinute()).isEqualTo(20);
            assertThat(context.getEnvironment().getProperty("server.address")).isEqualTo("127.0.0.1");
            assertThat(context.getEnvironment().getProperty("server.forward-headers-strategy")).isEqualTo("none");
            assertThat(context.getEnvironment().getProperty("server.port")).isEqualTo("8081");
            // Off unless the deployment sets both: the VPS has one proxy and uses X-Forwarded-For.
            assertThat(api.clientAddressHeader()).isEmpty();
            assertThat(api.clientAddressSecret()).isEmpty();
            // No crawler of any kind is deployed, so a queued request would have nothing to pick it up
            // and would stay queued for ever. On in the development default, off here.
            assertThat(context.getEnvironment().getProperty("seekfolio.crawl.emergency.enabled")).isEqualTo("false");
        });
    }

    @Test
    void theDevelopmentDefaultStillQueuesSoTheLocalRunAndTheTestsExerciseIt() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Minimal.class)
                .run(context -> assertThat(context.getEnvironment()
                        .getProperty("seekfolio.crawl.emergency.enabled")).isEqualTo("true"));
    }

    @Test
    void aManagedHostCanSupplyThePortAndMakeTheBindAddressReachable() {
        runner.withPropertyValues("SEEKFOLIO_API_CORS_ORIGIN=https://seekfolio.org", "PORT=10000",
                "SEEKFOLIO_BIND_ADDRESS=0.0.0.0").run(context -> {
                    assertThat(context).hasNotFailed();
                    // Render health-checks the container from outside and names the port itself.
                    assertThat(context.getEnvironment().getProperty("server.port")).isEqualTo("10000");
                    assertThat(context.getEnvironment().getProperty("server.address")).isEqualTo("0.0.0.0");
                });
    }

    @Test
    void theGuardedClientAddressHeaderIsConfigurableFromTheEnvironment() {
        runner.withPropertyValues("SEEKFOLIO_API_CORS_ORIGIN=https://seekfolio.org",
                "SEEKFOLIO_API_CLIENT_ADDRESS_HEADER=X-Seekfolio-Client-Address",
                "SEEKFOLIO_API_CLIENT_ADDRESS_SECRET=a-shared-secret").run(context -> {
                    assertThat(context).hasNotFailed();
                    ApiProperties api = context.getBean(ApiProperties.class);
                    assertThat(api.clientAddressHeader()).isEqualTo("X-Seekfolio-Client-Address");
                    assertThat(api.clientAddressSecret()).isEqualTo("a-shared-secret");
                });
    }

    @Test
    void anUnsetOriginStopsTheStartNamingTheVariable() {
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("SEEKFOLIO_API_CORS_ORIGIN");
        });
    }

    @Test
    void anOriginThatIsNotAnHttpsOriginStopsTheStart() {
        for (String bad : new String[] {"http://seekfolio.org", "https://seekfolio.org/app", "seekfolio.org"}) {
            runner.withPropertyValues("SEEKFOLIO_API_CORS_ORIGIN=" + bad).run(context -> {
                assertThat(context).as(bad).hasFailed();
                assertThat(rootMessage(context.getStartupFailure())).as(bad).contains("SEEKFOLIO_API_CORS_ORIGIN");
            });
        }
    }

    @Test
    void theDevelopmentDefaultsAreLoopbackAndUnthrottledWithoutTheProfile() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Minimal.class)
                .run(context -> {
                    ApiProperties api = context.getBean(ApiProperties.class);
                    assertThat(api.trustForwarded()).isFalse();
                    assertThat(api.rateLimit().burst()).isEqualTo(30);
                    // Loopback by default too: only this computer (and the local Caddy) can reach the API.
                    assertThat(context.getEnvironment().getProperty("server.address")).isEqualTo("127.0.0.1");
                });
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return String.valueOf(t.getMessage());
    }
}
