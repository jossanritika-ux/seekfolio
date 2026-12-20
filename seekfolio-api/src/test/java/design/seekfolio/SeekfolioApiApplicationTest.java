package design.seekfolio;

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
@SpringBootTest
@ActiveProfiles("test")
class SeekfolioApiApplicationTest {

    @Autowired
    private Environment environment;

    @Test
    void contextLoads() {
    }

    @Test
    void servesOnPort8081() {
        assertThat(environment.getProperty("server.port")).isEqualTo("8081");
    }

    @Test
    void datasourcePlaceholdersResolveFromSeekfolioDbEnvVars() {
        // Resolved, not literal: a placeholder with no default would either leave
        // "${...}" in place or fail the context outright.
        String url = environment.getProperty("spring.datasource.url");
        assertThat(url).doesNotContain("${");
        assertThat(url).startsWith("jdbc:postgresql://");

        assertThat(environment.getProperty("spring.datasource.username"))
                .isNotNull()
                .doesNotContain("${");
        assertThat(environment.getProperty("spring.datasource.password"))
                .isNotNull()
                .doesNotContain("${");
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
