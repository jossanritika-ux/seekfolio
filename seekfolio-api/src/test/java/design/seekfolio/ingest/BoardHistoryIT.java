package design.seekfolio.ingest;

import java.time.Instant;
import java.util.Set;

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

/** What a crawl teaches the registry, against a real PostgreSQL. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class BoardHistoryIT {

    private static final Instant T0 = Instant.parse("2026-12-21T12:00:00Z");
    private static final Board BOARD = new Board("greenhouse", "figma", "Figma");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BoardRegistry registry;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        RegistryTestDatabase.await(POSTGRES);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void oneBoard() {
        jdbc.update("DELETE FROM board");
        registry.upsertNew(BOARD, "SEED");
    }

    private <T> T column(String name, Class<T> type) {
        return jdbc.queryForObject("SELECT " + name + " FROM board WHERE token = 'figma'", type);
    }

    @Test
    void aSuccessfulCrawlUpdatesOpenJobsCountriesFamiliesAndTheListSizeAndCap() {
        registry.recordSuccess(BOARD, T0, 12, Set.of("US", "CA"), Set.of("design"), 3_000_000);

        assertThat(column("open_jobs", Integer.class)).isEqualTo(12);
        assertThat(column("countries::text", String.class)).isEqualTo("{CA,US}");
        assertThat(column("families::text", String.class)).isEqualTo("{design}");
        assertThat(column("avg_list_bytes", Long.class)).isEqualTo(3_000_000L);
        assertThat(column("size_cap_bytes", Long.class)).isEqualTo(6_000_000L);
        assertThat(column("last_success_at", java.sql.Timestamp.class).toInstant()).isEqualTo(T0);
        assertThat(registry.sizeCapBytes(BOARD)).hasValue(6_000_000L);

        registry.recordSuccess(BOARD, T0.plusSeconds(60), 9, Set.of("DE"), Set.of("tech"), 1_000_000);

        assertThat(column("open_jobs", Integer.class)).isEqualTo(9);
        assertThat(column("countries::text", String.class)).isEqualTo("{CA,DE,US}");
        assertThat(column("families::text", String.class)).isEqualTo("{design,tech}");
        assertThat(column("avg_list_bytes", Long.class)).isEqualTo(2_000_000L);
        assertThat(column("size_cap_bytes", Long.class)).isEqualTo(4_000_000L);
    }

    @Test
    void theCapHasAFloorAndTheHardCeilingAndAnUnknownSizeLeavesItAlone() {
        registry.recordSuccess(BOARD, T0, 1, Set.of(), Set.of(), 1_000);
        assertThat(column("size_cap_bytes", Long.class)).isEqualTo(BoardHistory.FLOOR_BYTES);

        registry.recordSuccess(BOARD, T0, 1, Set.of(), Set.of(), 0);
        assertThat(column("avg_list_bytes", Long.class)).isEqualTo(1_000L);

        jdbc.update("UPDATE board SET avg_list_bytes = NULL, size_cap_bytes = NULL");
        registry.recordSuccess(BOARD, T0, 1, Set.of(), Set.of(), 40_000_000L);
        assertThat(column("size_cap_bytes", Long.class)).isEqualTo(BoardHistory.CEILING_BYTES);
    }

    @Test
    void fiveConsecutiveFailuresDisableTheBoardAndASuccessResetsTheCounter() {
        for (int i = 0; i < 4; i++) {
            registry.recordFailure(BOARD, T0.plusSeconds(i));
        }
        assertThat(column("status", String.class)).isEqualTo("ACTIVE");
        assertThat(column("consecutive_failures", Integer.class)).isEqualTo(4);

        registry.recordSuccess(BOARD, T0.plusSeconds(10), 3, Set.of(), Set.of(), 100);
        assertThat(column("consecutive_failures", Integer.class)).isZero();

        for (int i = 0; i < 4; i++) {
            registry.recordFailure(BOARD, T0.plusSeconds(20 + i));
        }
        assertThat(column("status", String.class)).isEqualTo("ACTIVE");
        registry.recordFailure(BOARD, T0.plusSeconds(30));

        assertThat(column("status", String.class)).isEqualTo("DISABLED");
        assertThat(registry.schedulable()).isEmpty();
        assertThat(registry.activeBoards()).isEmpty();
    }

    @Test
    void aSuccessMakesANewBoardActiveAndPicksTheTier() {
        jdbc.update("UPDATE board SET status = 'NEW'");
        registry.recordSuccess(BOARD, T0, 0, Set.of(), Set.of(), 100);
        assertThat(column("status", String.class)).isEqualTo("ACTIVE");
        assertThat(column("tier", String.class)).isEqualTo("COLD");

        registry.recordSuccess(BOARD, T0, 5, Set.of(), Set.of(), 100);
        assertThat(column("tier", String.class)).isEqualTo("WARM");

        registry.markDemanded(java.util.List.of(BOARD), T0);
        assertThat(column("tier", String.class)).isEqualTo("HOT");
        registry.recordSuccess(BOARD, T0.plusSeconds(3600), 0, Set.of(), Set.of(), 100);
        assertThat(column("tier", String.class)).isEqualTo("HOT");
        registry.recordSuccess(BOARD, T0.plus(java.time.Duration.ofDays(15)), 5, Set.of(), Set.of(), 100);
        assertThat(column("tier", String.class)).isEqualTo("WARM");
    }

    @Test
    void aFailureNeverRevivesOrChangesADoNotCollectBoard() {
        jdbc.update("UPDATE board SET status = 'DO_NOT_COLLECT'");
        registry.recordFailure(BOARD, T0);
        assertThat(column("status", String.class)).isEqualTo("DO_NOT_COLLECT");
    }

    @Test
    void schedulableListsNewAndActiveWithTheirHistoryAndRegistryWritesNotifyListeners() {
        int[] changes = {0};
        registry.onChange(() -> changes[0]++);
        registry.markDemanded(java.util.List.of(BOARD), T0);
        registry.recordSuccess(BOARD, T0, 2, Set.of(), Set.of(), 10);

        BoardState state = registry.schedulable().get(0);
        assertThat(state.board()).isEqualTo(BOARD);
        assertThat(state.lastCrawledAt()).isEqualTo(T0);
        assertThat(state.lastDemandedAt()).isEqualTo(T0);
        assertThat(changes[0]).isEqualTo(1);

        registry.recordFailure(BOARD, T0);
        for (int i = 0; i < 4; i++) {
            registry.recordFailure(BOARD, T0);
        }
        assertThat(changes[0]).isGreaterThan(1);
    }
}
