package design.seekfolio.ingest;

import java.util.Set;

import design.seekfolio.jobs.BoardCount;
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

/** The registry seeded from the configured boards, against a real PostgreSQL migrated by the real Flyway scripts. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class BoardSeederIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BoardSeeder seeder;

    @Autowired
    private BoardRegistry registry;

    @Autowired
    private IngestProperties properties;

    @Autowired
    private BoardCount boardCount;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        RegistryTestDatabase.await(POSTGRES);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void emptyRegistry() {
        jdbc.update("DELETE FROM board");
    }

    private int rows() {
        return jdbc.queryForObject("SELECT count(*) FROM board", Integer.class);
    }

    @Test
    void theFirstStartInsertsEveryConfiguredBoardAsActiveWarmSeed() {
        assertThat(properties.boards()).hasSize(60);

        seeder.seed();

        assertThat(rows()).isEqualTo(60);
        assertThat(jdbc.queryForList("SELECT DISTINCT status || '/' || tier || '/' || discovered_by FROM board",
                String.class)).containsExactly("ACTIVE/WARM/SEED");
    }

    @Test
    void aSecondStartInsertsNothing() {
        seeder.seed();
        seeder.seed();

        assertThat(rows()).isEqualTo(60);
    }

    @Test
    void aDisabledOrDoNotCollectBoardIsNotResetAndAnEditedTierIsKept() {
        seeder.seed();
        jdbc.update("UPDATE board SET status = 'DISABLED' WHERE provider = 'greenhouse' AND token = 'figma'");
        jdbc.update("UPDATE board SET status = 'DO_NOT_COLLECT' WHERE provider = 'ashby' AND token = 'linear'");
        jdbc.update("UPDATE board SET tier = 'HOT' WHERE provider = 'greenhouse' AND token = 'airbnb'");

        seeder.seed();

        assertThat(rows()).isEqualTo(60);
        assertThat(jdbc.queryForObject("SELECT status FROM board WHERE token = 'figma'", String.class))
                .isEqualTo("DISABLED");
        assertThat(jdbc.queryForObject("SELECT status FROM board WHERE token = 'linear'", String.class))
                .isEqualTo("DO_NOT_COLLECT");
        assertThat(jdbc.queryForObject("SELECT tier FROM board WHERE token = 'airbnb'", String.class))
                .isEqualTo("HOT");
        assertThat(registry.activeBoards()).hasSize(58);
    }

    @Test
    void theRegistryHoldsTheConfiguredBoardsExactlyAndItsAllowListEqualsTheYamlOne() {
        seeder.seed();

        assertThat(registry.activeBoards()).containsExactlyInAnyOrderElementsOf(properties.boards());
        assertThat(DefaultPoliteHttpClient.allowedHosts(registry.activeBoards(), false))
                .isEqualTo(DefaultPoliteHttpClient.allowedHosts(properties.boards(), false));
        assertThat(DefaultPoliteHttpClient.allowedHosts(registry.activeBoards(), false)).contains(
                "boards-api.greenhouse.io", "api.ashbyhq.com", "api.lever.co", "salesforce.wd12.myworkdayjobs.com");
    }

    @Test
    void theAllowListExcludesADisabledBoardsHost() {
        jdbc.update("DELETE FROM board");
        registry.upsertNew(new Board("lever", "spotify", "Spotify"), "SEED");
        registry.upsertNew(new Board("workday", "etsy", "Etsy", new Board.Workday("etsy.wd5", "etsy", "Etsy_Careers")),
                "SEED");
        jdbc.update("UPDATE board SET status = 'DISABLED' WHERE provider = 'workday'");

        assertThat(DefaultPoliteHttpClient.allowedHosts(registry.activeBoards(), false))
                .isEqualTo(Set.of("api.lever.co"));
    }

    @Test
    void theBoardCountReadsTheRegistry() {
        seeder.seed();
        jdbc.update("UPDATE board SET status = 'DISABLED' WHERE token = 'figma'");

        assertThat(boardCount.get()).isEqualTo(59);
    }
}
