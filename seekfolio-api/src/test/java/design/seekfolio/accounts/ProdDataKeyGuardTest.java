package design.seekfolio.accounts;

import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real application.yml and application-prod.yml bind to {@link DataKeyProperties}; {@code prod}
 * refuses to start without a real data key, development needs none. No database, no web server.
 */
class ProdDataKeyGuardTest {

    @Configuration
    @EnableConfigurationProperties(DataKeyProperties.class)
    @ComponentScan(basePackages = "design.seekfolio.accounts", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*(ProdDataKeyGuard|DataCipher)"))
    static class Minimal {
    }

    private static final String GOOD = Base64.getEncoder().encodeToString(new byte[32]);

    private final ApplicationContextRunner dev = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Minimal.class);

    private final ApplicationContextRunner prod = dev.withPropertyValues("spring.profiles.active=prod");

    @Test
    void developmentNeedsNoKeyAndHasNoGuard() {
        dev.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(DataCipher.class).doesNotHaveBean(ProdDataKeyGuard.class);
        });
    }

    @Test
    void prodWithA32ByteKeyStarts() {
        prod.withPropertyValues("SEEKFOLIO_DATA_KEY=" + GOOD, "SEEKFOLIO_DATA_KEY_PREVIOUS=" + GOOD).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ProdDataKeyGuard.class).hasSingleBean(DataCipher.class);
        });
    }

    @Test
    void prodRefusesAMissingBlankShortOrMalformedKeyNamingTheVariableAndNeverTheValue() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[31]);
        prod.run(context -> {
            assertThat(context).as("missing").hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("SEEKFOLIO_DATA_KEY");
        });
        for (String bad : new String[] {"  ", shortKey, "!!!not-base64!!!", Base64.getEncoder().encodeToString(new byte[33])}) {
            prod.withPropertyValues("SEEKFOLIO_DATA_KEY=" + bad).run(context -> {
                assertThat(context).as(bad).hasFailed();
                assertThat(rootMessage(context.getStartupFailure())).as(bad).contains("SEEKFOLIO_DATA_KEY");
                if (!bad.isBlank()) {
                    assertThat(rootMessage(context.getStartupFailure())).as(bad).doesNotContain(bad);
                }
            });
        }
    }

    @Test
    void prodRefusesTheDevelopmentKeyAndAShortPreviousKey() {
        prod.withPropertyValues("SEEKFOLIO_DATA_KEY=" + DataKeyProperties.DEVELOPMENT_KEY).run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("SEEKFOLIO_DATA_KEY")
                    .doesNotContain(DataKeyProperties.DEVELOPMENT_KEY);
        });
        prod.withPropertyValues("SEEKFOLIO_DATA_KEY=" + GOOD,
                "SEEKFOLIO_DATA_KEY_PREVIOUS=" + Base64.getEncoder().encodeToString(new byte[8])).run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("SEEKFOLIO_DATA_KEY_PREVIOUS");
        });
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return String.valueOf(t.getMessage());
    }
}
