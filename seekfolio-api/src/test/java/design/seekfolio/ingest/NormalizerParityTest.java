package design.seekfolio.ingest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.ingest.adapters.RawFixtures;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.PostedPrecision;
import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The automated guard on "the frontend's behaviour must not change": the Java
 * normalizer must reproduce, field for field, what the real JavaScript in live.js
 * produced for the same recorded payloads ({@code fixtures/golden}, written by
 * {@code the retired tools/capture-goldens.mjs}).
 *
 * <p>The raw payloads reach the normalizer through the real source adapters, served by a
 * stub {@code PoliteHttpClient} from {@code fixtures/raw}, with the clock frozen where the
 * goldens froze it.
 *
 * <p>Three goldens are intentionally not compared field for field, each with its own
 * dedicated test below: {@code ashby-edge-null-title} (JS keeps a null title, the adapter
 * skips the posting), {@code lever-edge-null-url} (JS keeps the job with an empty url, the
 * adapter skips it) and {@code lever-edge-future-dated-posted} (JS leaves a future date
 * alone, Java clamps it).
 */
class NormalizerParityTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path GOLDEN = Path.of("src/test/resources/fixtures/golden");
    private static final Normalizer NORMALIZER = new Normalizer(RawFixtures.CLOCK);
    private static final String NULL_TITLE = "ashby-edge-null-title";
    private static final String NULL_URL = "lever-edge-null-url";
    private static final String FUTURE_DATED = "lever-edge-future-dated-posted";

    static Stream<String> fixtures() {
        return RawFixtures.boards();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void javaNormalizerMatchesJsGolden(String board) {
        if (board.equals(NULL_TITLE) || board.equals(NULL_URL)) {
            return; // dedicated tests below
        }
        JsonNode golden = golden(board);
        List<Optional<Job>> jobs = RawFixtures.fetch(board).postings().stream().map(NORMALIZER::normalize).toList();

        assertThat(jobs).as("number of postings").hasSize(golden.size());
        for (int i = 0; i < golden.size(); i++) {
            JsonNode g = golden.get(i);
            Job job = jobs.get(i).orElseThrow(() -> new AssertionError("skipped a posting the JS kept"));
            String at = board + "[" + i + "] " + g.get("id").asText();
            assertThat(job.id()).as(at + " id").isEqualTo(g.get("id").asText());
            assertThat(job.company()).as(at + " company").isEqualTo(g.get("company").asText());
            assertThat(job.title()).as(at + " title").isEqualTo(g.get("title").asText());
            assertThat(job.location()).as(at + " location").isEqualTo(g.get("location").asText());
            assertThat(job.workplace()).as(at + " workplace").isEqualTo(g.get("workplace").asText());
            assertThat(job.url()).as(at + " url").isEqualTo(g.get("url").asText());
            assertThat(job.descriptionText()).as(at + " text").isEqualTo(g.get("text").asText());
            assertThat(job.foreignOnly()).as(at + " foreign").isEqualTo(g.get("foreign").asBoolean());
            assertSalary(board, at, job, g.get("salary"));
            if (!board.equals(FUTURE_DATED)) {
                assertThat(job.postedAt()).as(at + " posted").isEqualTo(instantOf(g.get("posted")));
                assertThat(job.postedPrecision()).as(at + " precision").isEqualTo(PostedPrecision.TIMESTAMP);
            }
        }
    }

    @Test
    void countryComesFromTheStructuredFieldsOfEachSource() {
        assertThat(countries("lever-palantir")).containsExactly("GB", "US", "US", "US", "GB");
        // Ashby: the postalAddress country name; Lever edge fixtures carry the real payload's country.
        // "European Union" is a region, not a country: none.
        assertThat(countries("ashby-linear")).containsExactly("US", "US", null, "US", null);
        assertThat(countries("lever-edge-hourly-pay")).containsExactly("GB");
        // Greenhouse has no structured country; the location text decides.
        assertThat(countries("greenhouse-figma")).containsExactly("DE", "US");
    }

    private static List<String> countries(String board) {
        return RawFixtures.fetch(board).postings().stream().map(NORMALIZER::normalize)
                .map(j -> j.orElseThrow().country()).toList();
    }

    @Test
    void nullTitleIsSkippedWhereJsKeptIt() {
        JsonNode golden = golden(NULL_TITLE);
        assertThat(golden.get(0).get("title").isNull()).isTrue();
        assertThat(RawFixtures.fetch(NULL_TITLE).postings()).isEmpty();
    }

    @Test
    void nullUrlIsSkippedWhereJsKeptItWithAnEmptyUrl() {
        JsonNode golden = golden(NULL_URL);
        assertThat(golden).hasSize(1);
        assertThat(golden.get(0).get("url").asText()).isEmpty();
        assertThat(RawFixtures.fetch(NULL_URL).postings()).isEmpty();
    }

    @Test
    void futureDatedPostingIsClampedWhereJsLeftItAlone() {
        JsonNode g = golden(FUTURE_DATED).get(0);
        assertThat(instantOf(g.get("posted"))).isAfter(RawFixtures.NOW);
        Job job = NORMALIZER.normalize(RawFixtures.fetch(FUTURE_DATED).postings().get(0)).orElseThrow();
        assertThat(job.postedAt()).isEqualTo(RawFixtures.NOW);
        assertThat(job.postedPrecision()).isEqualTo(PostedPrecision.DATE);
    }

    @Test
    void scriptTextSurvivesAsInertTextLikeTheBrowser() {
        // Guards the DataNode collection in HtmlToText: parity here is what proves it.
        Job job = NORMALIZER.normalize(RawFixtures.fetch("greenhouse-edge-script-in-description").postings().get(0)).orElseThrow();
        assertThat(job.descriptionText()).isEqualTo("Design the onboarding flow.\nalert(\"xss\")Apply here.");
    }

    private static JsonNode golden(String board) {
        try {
            return JSON.readTree(Files.readString(GOLDEN.resolve("normalized-" + board + ".json")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Independent of the code under test: the goldens hold an epoch number or an offset ISO string. */
    private static Instant instantOf(JsonNode posted) {
        return posted.isNumber() ? Instant.ofEpochMilli(posted.asLong())
                : OffsetDateTime.parse(posted.asText()).toInstant();
    }

    /**
     * Pay the JS also found must be numerically identical (USD, per year). Where the JS found
     * none, Java may now find pay only in the three fixtures whose pay the JS hid (Task 5b:
     * non-USD and hourly pay are shown), each with its own exact expectation.
     */
    private static final Map<String, Salary> NEW_PAY = Map.of(
            "greenhouse-edge-nonusd-pay", Salary.of(90_000, 110_000, "GBP", PayPeriod.YEAR),
            "lever-edge-nonusd-pay", Salary.of(90_000, 110_000, "GBP", PayPeriod.YEAR),
            "lever-edge-hourly-pay", Salary.of(45, 60, "USD", PayPeriod.HOUR));

    private static void assertSalary(String board, String at, Job job, JsonNode golden) {
        if (NEW_PAY.containsKey(board)) {
            assertThat(golden.isNull()).as(at + " golden hid this pay").isTrue();
            assertThat(job.salary()).as(at + " salary").isEqualTo(NEW_PAY.get(board));
        } else if (golden == null || golden.isNull()) {
            assertThat(job.salary()).as(at + " salary").isNull();
        } else {
            assertThat(job.salary()).as(at + " salary").isEqualTo(new Salary(
                    golden.get("min").decimalValue(), golden.get("max").decimalValue(), "USD", PayPeriod.YEAR));
        }
    }
}
