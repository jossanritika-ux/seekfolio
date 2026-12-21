package design.seekfolio.ingest;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link JdbcProbeMisses} and the migration behind it, against a real PostgreSQL. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class JdbcProbeMissesIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ProbeMisses misses;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        RegistryTestDatabase.await(POSTGRES);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void empty() {
        jdbc.update("DELETE FROM board_probe_miss");
    }

    @Test
    void aMissIsFoundOnlyFromItsTimeOnward() {
        Instant at = Instant.parse("2026-12-01T00:00:00Z");
        misses.recordMiss("figma", at);

        assertThat(misses.missedSince("figma", at.minusSeconds(1))).isTrue();
        assertThat(misses.missedSince("figma", at)).isTrue();
        assertThat(misses.missedSince("figma", at.plusSeconds(1))).isFalse();
        assertThat(misses.missedSince("other", at.minusSeconds(1))).isFalse();
    }

    @Test
    void recordingAgainReplacesTheTime() {
        misses.recordMiss("figma", Instant.parse("2026-11-01T00:00:00Z"));
        misses.recordMiss("figma", Instant.parse("2026-12-01T00:00:00Z"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM board_probe_miss", Integer.class)).isEqualTo(1);
        assertThat(misses.missedSince("figma", Instant.parse("2026-11-30T00:00:00Z"))).isTrue();
    }
}
