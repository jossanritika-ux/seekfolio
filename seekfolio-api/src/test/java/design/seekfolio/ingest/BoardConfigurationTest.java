package design.seekfolio.ingest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The board list is configuration ({@code seekfolio.ingest.boards}). It must contain every board
 * of the frontend's own {@code BOARDS} (minus Workday), which {@code the retired tools/capture-goldens.mjs}
 * writes to {@code fixtures/boards.json}, and no more than the extra boards listed here, so
 * neither a dropped frontend board nor an accidental edit goes unnoticed.
 */
class BoardConfigurationTest {

    private static final Path BOARDS_JSON = Path.of("src/test/resources/fixtures/boards.json");

    @EnableConfigurationProperties(IngestProperties.class)
    static class Config {
    }

    /** The configured boards with their logo domains dropped, to compare with boards that name none. */
    private static List<Board> configured() {
        return configuredWithLogos().stream()
                .map(b -> new Board(b.provider(), b.token(), b.company(), b.workday())).toList();
    }

    private static List<Board> configuredWithLogos() {
        List<Board>[] out = new List[1];
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Config.class)
                .run(ctx -> out[0] = ctx.getBean(IngestProperties.class).boards());
        return out[0];
    }

    private static List<Board> expected() {
        try {
            JsonNode json = new ObjectMapper().readTree(Files.readString(BOARDS_JSON));
            return java.util.stream.StreamSupport.stream(json.spliterator(), false)
                    .map(b -> new Board(b.get("provider").asText(), b.get("token").asText(), b.get("company").asText()))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Boards added on top of live.js BOARDS, verified by {@code make probe-boards} on 2026-12-20. */
    private static final List<Board> EXTRA = List.of(
            new Board("greenhouse", "okta", "Okta"), new Board("greenhouse", "elastic", "Elastic"),
            new Board("greenhouse", "samsara", "Samsara"), new Board("greenhouse", "brex", "Brex"),
            new Board("greenhouse", "roblox", "Roblox"), new Board("greenhouse", "flexport", "Flexport"),
            new Board("greenhouse", "affirm", "Affirm"), new Board("greenhouse", "robinhood", "Robinhood"),
            new Board("greenhouse", "block", "Block"), new Board("greenhouse", "intercom", "Intercom"),
            new Board("greenhouse", "scaleai", "Scale AI"), new Board("greenhouse", "klaviyo", "Klaviyo"),
            new Board("greenhouse", "twilio", "Twilio"), new Board("greenhouse", "gusto", "Gusto"),
            new Board("greenhouse", "vercel", "Vercel"), new Board("greenhouse", "chime", "Chime"),
            new Board("greenhouse", "sofi", "SoFi"), new Board("greenhouse", "mercury", "Mercury"),
            new Board("greenhouse", "peloton", "Peloton"), new Board("greenhouse", "pagerduty", "PagerDuty"),
            new Board("greenhouse", "mixpanel", "Mixpanel"), new Board("greenhouse", "squarespace", "Squarespace"),
            new Board("ashby", "snowflake", "Snowflake"), new Board("ashby", "harvey", "Harvey"),
            new Board("ashby", "perplexity", "Perplexity"), new Board("ashby", "cohere", "Cohere"),
            new Board("ashby", "plaid", "Plaid"), new Board("ashby", "supabase", "Supabase"),
            new Board("ashby", "amplitude", "Amplitude"), new Board("ashby", "openai", "OpenAI"),
            new Board("ashby", "airwallex", "Airwallex"), new Board("lever", "palantir", "Palantir"),
            new Board("greenhouse", "eventbriteinc", "Eventbrite"), new Board("ashby", "ironcladhq", "Ironclad"),
            new Board("greenhouse", "hubspotjobs", "HubSpot"));

    private static final List<Board> WORKDAY = List.of(
            new Board("workday", "salesforce", "Salesforce",
                    new Board.Workday("salesforce.wd12", "salesforce", "External_Career_Site")),
            new Board("workday", "expedia", "Expedia", new Board.Workday("expedia.wd108", "expedia", "search")),
            new Board("workday", "etsy", "Etsy", new Board.Workday("etsy.wd5", "etsy", "Etsy_Careers")));

    @Test
    void everyFrontendBoardIsConfiguredWithTheSameProviderTokenAndCompany() {
        assertThat(expected()).hasSize(22);
        assertThat(configured()).containsAll(expected());
    }

    @Test
    void noBoardIsConfiguredTwice() {
        List<Board> configured = configured();
        assertThat(configured.stream().map(Board::source).toList()).doesNotHaveDuplicates();
        assertThat(configured.stream().map(Board::company).toList()).doesNotHaveDuplicates();
    }

    @Test
    void theBoardsBeyondTheFrontendListAreExactlyTheVerifiedOnesAndTheWorkdayPair() {
        List<Board> beyond = new java.util.ArrayList<>(configured());
        beyond.removeAll(expected());

        assertThat(EXTRA).hasSize(35);
        assertThat(beyond).containsExactlyInAnyOrderElementsOf(
                java.util.stream.Stream.concat(EXTRA.stream(), WORKDAY.stream()).toList());
        assertThat(configured()).hasSize(22 + 35 + 3);
    }

    /** live.js filters Workday out of BOARDS, so these come from server.py's WORKDAY table (Etsy was added after). */
    @Test
    void theWorkdayBoardsAreConfiguredWithTheirSiteAddress() {
        assertThat(configured().stream().filter(b -> b.provider().equals("workday")).toList())
                .containsExactlyInAnyOrderElementsOf(WORKDAY);
    }

    @Test
    void everyConfiguredBoardNamesItsLogoDomainAndTheFrontendOnesAreThoseOfLiveJs() {
        List<Board> boards = configuredWithLogos();

        assertThat(boards).allSatisfy(b -> assertThat(b.logoDomain()).as(b.company()).matches(Board.LOGO_DOMAIN));
        assertThat(boards.stream().map(Board::logoDomain).toList()).doesNotHaveDuplicates();
        // live.js DOMAINS, where Expedia is expediagroup.com.
        assertThat(boards.stream().filter(b -> List.of("Figma", "Notion", "Datadog", "Expedia", "Salesforce")
                .contains(b.company())).map(b -> b.company() + "=" + b.logoDomain()).toList())
                .containsExactlyInAnyOrder("Figma=figma.com", "Notion=notion.so", "Datadog=datadoghq.com",
                        "Expedia=expediagroup.com", "Salesforce=salesforce.com");
    }

    @Test
    void aLogoDomainIsAStrictLowerCaseHostNameOrAbsent() {
        assertThat(new Board("lever", "a", "A", null, "figma.com").logoDomain()).isEqualTo("figma.com");
        assertThat(new Board("lever", "a", "A", null, "docs.example.co.uk").logoDomain()).isEqualTo("docs.example.co.uk");
        assertThat(new Board("lever", "a", "A", null, null).logoDomain()).isNull();
        assertThat(new Board("lever", "a", "A", null, "").logoDomain()).isNull();
        for (String bad : List.of("https://figma.com", "figma.com/x", "figma.com:443", "user@figma.com", "Figma.com",
                "figma", "-figma.com", "figma-.com", "fig ma.com", "figma.com.", ".figma.com", "figma..com", "a.b",
                "x".repeat(64) + ".com", "figma.com\n")) {
            assertThatThrownBy(() -> new Board("lever", "a", "A", null, bad))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("board a has an invalid logoDomain");
        }
    }

    @Test
    void aWorkdayBoardNeedsAValidHostTenantAndSiteAndOnlyAWorkdayBoardHasThem() {
        Board.Workday ok = new Board.Workday("a.wd1", "a", "Site");
        assertThat(new Board("workday", "a", "A", ok).source()).isEqualTo("workday:a");
        for (Board.Workday bad : List.of(new Board.Workday("a/b", "a", "s"), new Board.Workday("a", "../a", "s"),
                new Board.Workday("a", "a", "s s"), new Board.Workday("", "a", "s"), new Board.Workday("a", null, "s"),
                new Board.Workday("a", "a", "s".repeat(65)), new Board.Workday("a", "a", "s?x=1"))) {
            assertThatThrownBy(() -> new Board("workday", "a", "A", bad))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("workday board a")
                    .hasMessageNotContaining("s?x=1").hasMessageNotContaining("../a").hasMessageNotContaining("a/b");
        }
        assertThatThrownBy(() -> new Board("workday", "a", "A")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("lever", "a", "A", ok)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBoardWithAnUnsafeTokenOrUnknownProviderIsRejected() {
        assertThatThrownBy(() -> new Board("greenhouse", "../x", "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("greenhouse", "", "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("greenhouse", "a".repeat(65), "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("evil", "x", "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("lever", null, "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board(null, "x", "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("lever", "x", " ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noBoardsConfiguredIsAnEmptyList() {
        assertThat(new IngestProperties(null).boards()).isEmpty();
    }

    @Test
    void aBoardNamesItsSource() {
        assertThat(new Board("greenhouse", "figma", "Figma").source()).isEqualTo("greenhouse:figma");
    }
}
