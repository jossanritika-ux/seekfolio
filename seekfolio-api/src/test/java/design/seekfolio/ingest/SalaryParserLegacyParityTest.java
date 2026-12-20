package design.seekfolio.ingest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The regression guard for "pay the frontend showed must still show". Whenever the legacy
 * live.js regex ({@link LegacySalaryOracle}) finds a salary in a text, the extended parser
 * must return the same min and max as USD per year, except for the few texts listed in
 * {@link #DIFFERS}, each of which carries explicit evidence next to the range and has its own
 * named test below saying why it legitimately differs.
 */
class SalaryParserLegacyParityTest {

    /** Text the extended parser reads differently on purpose, with the reason. */
    private static final Map<String, String> OLD_DIFFERS = Map.of(
            "$120,000 - $150,000 CAD", "an explicit CAD code adjacent to the range",
            "$45,000 - $60,000 per hour", "explicit hourly evidence the amounts fail",
            "$5,000 - $6,000 per month", "explicit monthly evidence, fails the year floor the JS used",
            "$12,000 - $15,000 a month", "explicit monthly evidence adjacent to the range",
            "$100,000 - $120,000 per week", "explicit weekly evidence the amounts fail",
            "$30,000 - $40,000 GBP", "an explicit GBP code beats the bare $ sign (round 3), so GBP not USD",
            "$100,000 - $200,000 bonus", "the next word says it is a bonus, not a salary");

    /**
     * A new currency beside a range the legacy regex read as USD per year. Each is an
     * intentional difference: the posting names the currency, so the pay is shown in it.
     * Row: text, currency now read.
     */
    private static final Map<String, String> NEW_CURRENCY = new java.util.LinkedHashMap<>();

    static {
        String[][] rows = {
            {"NZD $100,000 - $130,000", "NZD"}, {"$100,000 - $130,000 NZD", "NZD"},
            {"$90,000 - $110,000 CHF", "CHF"}, {"CHF $100,000 - $130,000", "CHF"},
            {"$300,000 - $400,000 SEK", "SEK"}, {"$500,000 - $700,000 NOK", "NOK"},
            {"$40,000 - $60,000 PLN", "PLN"}, {"$60,000 - $80,000 SGD", "SGD"},
            {"SGD $90,000 - $120,000", "SGD"}, {"$60,000 - $90,000 AED", "AED"},
            {"$50,000 - $70,000 BRL", "BRL"}, {"$800,000 - $900,000 MXN", "MXN"},
            {"$200,000 - $300,000 HKD", "HKD"}, {"$600,000 - $900,000 JPY", "JPY"},
            {"$50,000 - $70,000 ZAR", "ZAR"}, {"HKD $400,000 - $600,000", "HKD"},
            {"$100,000 - $140,000 DKK", "DKK"}, {"$70,000 - $90,000 NZD per year", "NZD"}};
        for (String[] row : rows) {
            NEW_CURRENCY.put(row[0], row[1]);
        }
    }

    private static final Map<String, String> DIFFERS = differs();

    private static Map<String, String> differs() {
        Map<String, String> all = new java.util.HashMap<>(OLD_DIFFERS);
        NEW_CURRENCY.keySet().forEach(t -> all.put(t, "a new currency named next to the range"));
        return Map.copyOf(all);
    }

    private static final List<String> SYNTHETIC = List.of(
            "$150,000 - $180,000",
            "$150,000 – $180,000",
            "$150,000 — $180,000",
            "$150,000 to $180,000",
            "$150,000 USD - $180,000",
            "$150,000 USD to $180,000 USD",
            "$150000-180000",
            "$150000 - $180000",
            "$ 150,000 - $ 180,000",
            "Salary: $150,000 - $180,000 plus equity and benefits.",
            "The base pay range is $150,000 - $180,000, depending on location.",
            "The range for this role is $120,000-$150,000 per year.",
            "Compensation\n$120,000 - $150,000\nBenefits include health and dental.",
            "Pay\n\n$90,000 - $110,000\n\nApply now",
            "We offer competitive pay ($95,000 - $130,000), 401(k) with match, 20 days PTO, and a learning budget.",
            "Benefits: medical, dental, vision. Base salary $100,000 - $125,000. Equity: yes. Hybrid 3 days a week.",
            "Salary: $150,000 - $180,000, hybrid 3 days a week in office",
            "$150,000 - $180,000. Weekly 1:1s with your manager",
            "$150,000 - $180,000\n\nWeekly team lunch",
            "$150,000 - $180,000 + daily standups",
            "$150,000 - $180,000 plus monthly stipend",
            "Not an hourly role. Salary: $150,000 - $180,000",
            "$100,000 - $120,000. CAD/CAM experience required",
            "Daily standups, weekly planning. Pay $110,000 - $140,000.",
            "US: $90,000-$110,000 UK: £80,000-£90,000",
            "$85,000 to $105,000 a year",
            "$85,000 - $105,000 annually",
            "$85,000 - $105,000 annual salary",
            "Annual salary $85,000 - $105,000",
            "$30,000 - $40,000",
            "$200,000 - $300,000",
            "$29,000 - $31,000",
            "$180,000 - $150,000",
            "Between $100,000 and $120,000",
            "up to $150,000 - $180,000",
            "from $150,000 to $180,000",
            "The $20,000 - $25,000 bonus and the $120,000 - $150,000 salary",
            "Pay: $120,000 - $150,000 (US) | £90,000 - £110,000 (UK)",
            "$120,000 - $150,000 CAD",
            "$45,000 - $60,000 per hour",
            "$5,000 - $6,000 per month",
            "$12,000 - $15,000 a month",
            "$100,000 - $120,000 per week",
            "$30,000 - $40,000 GBP",
            "$150,000 - $180,000, 3 days a week",
            "$150,000 - $180,000 (2 days a week in office)",
            "$100,000 - $200,000 bonus",
            "$150,000 - $180,000 monthly stipend",
            "$90,000 - $110,000 monthly bonus",
            "$120,000 - $150,000 weekly 1:1s",
            "$100,000 - $130,000 daily standups",
            "$100,000 - $130,000 hourly collaboration",
            "USD $150,000 - $180,000",
            "USD$150,000 - $180,000");

    static Stream<String> corpus() {
        List<String> all = new ArrayList<>(SYNTHETIC);
        all.addAll(NEW_CURRENCY.keySet());
        try (Stream<Path> files = Files.list(Path.of("src/test/resources/fixtures/golden"))) {
            for (Path p : files.sorted().toList()) {
                for (JsonNode job : new ObjectMapper().readTree(Files.readString(p))) {
                    all.add(job.get("text").asText());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return all.stream();
    }

    @Test
    void theCorpusIsLargeEnoughToMeanSomething() {
        assertThat(corpus().count()).isGreaterThanOrEqualTo(40);
        assertThat(corpus().filter(t -> LegacySalaryOracle.fromText(t).isPresent()).count()).isGreaterThanOrEqualTo(25);
    }

    @ParameterizedTest
    @MethodSource("corpus")
    void whateverTheOldRegexFoundTheExtendedParserFindsToo(String text) {
        Optional<long[]> legacy = LegacySalaryOracle.fromText(text);
        if (legacy.isEmpty() || DIFFERS.containsKey(text)) {
            return;
        }
        Optional<Salary> now = SalaryParser.fromText(text);
        assertThat(now).as("the old regex found pay in this text").isPresent();
        assertThat(now.get().min()).isEqualByComparingTo(String.valueOf(legacy.get()[0]));
        assertThat(now.get().max()).isEqualByComparingTo(String.valueOf(legacy.get()[1]));
        assertThat(now.get().currency()).isEqualTo("USD");
        assertThat(now.get().period()).isEqualTo(PayPeriod.YEAR);
    }

    /**
     * The legacy regex showed "$100k-$200k" as pay for a bonus. Showing a bonus as a salary is
     * the worst outcome: wrong pay stated confidently. So the next-word deny list makes this
     * a deliberate difference.
     */
    @Test
    void aBonusRangeIsNotPayAnyMore() {
        assertThat(LegacySalaryOracle.fromText("$100,000 - $200,000 bonus")).isPresent();
        assertThat(SalaryParser.fromText("$100,000 - $200,000 bonus")).isEmpty();
    }

    @Test
    void anAdjacentCadCodeIsCadNotUsd() {
        assertThat(SalaryParser.fromText("$120,000 - $150,000 CAD").orElseThrow().currency()).isEqualTo("CAD");
    }

    @Test
    void anExplicitGbpCodeBeatsABareDollarSign() {
        assertThat(SalaryParser.fromText("$30,000 - $40,000 GBP").orElseThrow().currency()).isEqualTo("GBP");
        assertThat(SalaryParser.fromText("£30,000 - £40,000 GBP").orElseThrow().currency()).isEqualTo("GBP");
    }

    @Test
    void anAdjacentHourlyPhraseTheAmountsFailIsNotPay() {
        assertThat(SalaryParser.fromText("$45,000 - $60,000 per hour")).isEmpty();
        assertThat(SalaryParser.fromText("$100,000 - $120,000 per week")).isEmpty();
    }

    @Test
    void anAdjacentMonthlyPhraseIsMonthlyPay() {
        assertThat(SalaryParser.fromText("$5,000 - $6,000 per month").orElseThrow().period()).isEqualTo(PayPeriod.MONTH);
        assertThat(SalaryParser.fromText("$12,000 - $15,000 a month").orElseThrow().period()).isEqualTo(PayPeriod.MONTH);
    }

    static Stream<org.junit.jupiter.params.provider.Arguments> newCurrencyCases() {
        return NEW_CURRENCY.entrySet().stream()
                .map(e -> org.junit.jupiter.params.provider.Arguments.of(e.getKey(), e.getValue()));
    }

    @ParameterizedTest(name = "{0} was USD in the legacy regex and is {1} now")
    @MethodSource("newCurrencyCases")
    void aNewCurrencyNextToTheRangeIsAnIntentionalDifference(String text, String currency) {
        Optional<long[]> legacy = LegacySalaryOracle.fromText(text);
        assertThat(legacy).as("the legacy regex read this as USD pay").isPresent();
        Salary now = SalaryParser.fromText(text).orElseThrow();
        assertThat(now.currency()).isEqualTo(currency);
        // No period word: the new currency has no tuned row, so no year is claimed for it.
        assertThat(now.period()).isEqualTo(text.contains("per year") ? PayPeriod.YEAR : PayPeriod.UNSPECIFIED);
        assertThat(now.min()).isEqualByComparingTo(String.valueOf(legacy.get()[0]));
        assertThat(now.max()).isEqualByComparingTo(String.valueOf(legacy.get()[1]));
    }

    @Test
    void thereAreAtLeastFifteenNewCurrencyDifferences() {
        assertThat(NEW_CURRENCY.size()).isGreaterThanOrEqualTo(15);
    }
}
