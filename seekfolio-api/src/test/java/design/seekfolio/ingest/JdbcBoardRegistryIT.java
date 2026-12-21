package design.seekfolio.ingest;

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

/** {@link JdbcBoardRegistry} against a real PostgreSQL. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class JdbcBoardRegistryIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Board WORKDAY = new Board("workday", "etsy", "Etsy",
            new Board.Workday("etsy.wd5", "etsy", "Etsy_Careers"), "etsy.com");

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
    void emptyRegistry() {
        jdbc.update("DELETE FROM board");
    }

    @Test
    void aBoardRoundTripsWithItsWorkdayAddressAndLogoDomain() {
        registry.upsertNew(WORKDAY, "PROBE");
        Board plain = new Board("greenhouse", "figma", "Figma", null, "figma.com");
        registry.upsertNew(plain, "SEED");

        assertThat(registry.find("workday", "etsy")).contains(WORKDAY);
        assertThat(registry.find("greenhouse", "figma")).contains(plain);
        assertThat(registry.find("greenhouse", "nobody")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT discovered_by FROM board WHERE token = 'etsy'", String.class))
                .isEqualTo("PROBE");
    }

    @Test
    void upsertNewNeverChangesAnExistingRow() {
        registry.upsertNew(new Board("lever", "spotify", "Spotify"), "SEED");
        jdbc.update("UPDATE board SET status = 'DO_NOT_COLLECT', tier = 'COLD'");

        registry.upsertNew(new Board("lever", "spotify", "Spotify Renamed"), "PROBE");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM board", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status || tier || company || discovered_by FROM board", String.class))
                .isEqualTo("DO_NOT_COLLECTCOLDSpotifySEED");
        assertThat(registry.activeBoards()).isEmpty();
        assertThat(registry.find("lever", "spotify")).isPresent();
    }

    @Test
    void activeBoardsAreTheActiveOnesOldestFirst() {
        registry.upsertNew(new Board("greenhouse", "b", "B"), "SEED");
        registry.upsertNew(new Board("greenhouse", "a", "A"), "SEED");
        registry.upsertNew(new Board("greenhouse", "c", "C"), "SEED");
        jdbc.update("UPDATE board SET status = 'PAUSED' WHERE token = 'a'");

        assertThat(registry.activeBoards()).extracting(Board::token).containsExactly("b", "c");
    }

    @Test
    void aProbedBoardIsAddedAsNewColdByAProbeAndNeverTouchesAnExistingRow() {
        assertThat(registry.addProbed(new Board("lever", "spotify", "Spotify", null, "spotify.com"))).isTrue();

        assertThat(jdbc.queryForObject("SELECT status || tier || discovered_by FROM board", String.class))
                .isEqualTo("NEWCOLDPROBE");
        assertThat(registry.activeBoards()).isEmpty();
        assertThat(registry.schedulable()).hasSize(1);

        jdbc.update("UPDATE board SET status = 'DO_NOT_COLLECT'");
        assertThat(registry.addProbed(new Board("lever", "spotify", "Spotify"))).isFalse();
        assertThat(jdbc.queryForObject("SELECT status FROM board", String.class)).isEqualTo("DO_NOT_COLLECT");
    }

    @Test
    void aTakedownIsFoundByCompanyIgnoringCase() {
        registry.upsertNew(new Board("lever", "acme", "Acme Corp"), "SEED");
        registry.upsertNew(new Board("lever", "other", "Other"), "SEED");
        jdbc.update("UPDATE board SET status = 'DO_NOT_COLLECT' WHERE token = 'acme'");

        assertThat(registry.takedown("ACME corp")).isTrue();
        assertThat(registry.takedown("Other")).isFalse();
        assertThat(registry.tokensByCompany()).containsOnlyKeys("Other");
    }

    @Test
    void tokensByCompanyKeepsAWorkdayCompanyWithNoToken() {
        registry.upsertNew(WORKDAY, "SEED");
        registry.upsertNew(new Board("greenhouse", "etsy", "Etsy"), "SEED");

        assertThat(registry.tokensByCompany()).containsEntry("Etsy", java.util.List.of("etsy"));
    }
}
