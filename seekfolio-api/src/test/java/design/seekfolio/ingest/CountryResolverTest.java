package design.seekfolio.ingest;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A job's country decides what a bare "$" means, so a wrong guess shows wrong pay as fact.
 * The corpus below was written before the rules: real fixture locations, the known collision
 * traps (Paris TX, London ON, Washington, Georgia, CA the state versus CA the country, Perth,
 * Sydney, Dublin) and realistic multi-location strings. "-" means no single country: empty.
 */
class CountryResolverTest {

    private static Arguments c(String location, String expected) {
        return Arguments.of(location, expected);
    }

    static Stream<Arguments> corpus() {
        return Stream.of(
                // real fixture locations
                c("Seattle, WA", "US"), c("New York, NY", "US"), c("Washington, D.C.", "US"),
                c("London, United Kingdom", "GB"), c("London", "GB"), c("Berlin, Germany", "DE"),
                c("San Francisco, CA • New York, NY • United States", "US"), c("North America", "-"),
                c("Europe", "-"), c("North America; Europe", "-"),
                // countries and aliases
                c("United States", "US"), c("USA", "US"), c("US", "US"), c("U.S.", "US"),
                c("United States of America", "US"), c("Canada", "CA"), c("United Kingdom", "GB"),
                c("UK", "GB"), c("England", "GB"), c("Scotland", "GB"), c("Ireland", "IE"),
                c("Germany", "DE"), c("France", "FR"), c("Netherlands", "NL"), c("Sweden", "SE"),
                c("Israel", "IL"), c("India", "IN"), c("Singapore", "SG"), c("Australia", "AU"),
                c("Japan", "JP"), c("Mexico", "MX"), c("Brazil", "BR"), c("New Zealand", "NZ"),
                c("CANADA", "CA"), c("canada", "CA"), c("CA", "CA"),
                // remote and filler
                c("Remote", "-"), c("Hybrid", "-"), c("Anywhere", "-"), c("Remote - US", "US"),
                c("Remote, Canada", "CA"), c("Remote - Canada", "CA"), c("US Remote", "US"),
                c("Hybrid - London, UK", "GB"), c("Remote, CA", "-"), c("Remote - CA", "-"),
                c("Remote (US)", "US"), c("Seattle, WA (Hybrid)", "US"), c("Worldwide", "-"),
                c("EMEA", "-"), c("APAC", "-"), c("", "-"), c("   ", "-"),
                // US states and cities
                c("Austin, TX", "US"), c("Boston, MA", "US"), c("Chicago, IL", "US"), c("Denver, Colorado", "US"),
                c("Brooklyn, New York", "US"), c("Washington", "US"), c("Washington, DC", "US"),
                c("Washington State", "-"), c("Seattle", "US"), c("San Francisco", "US"), c("Palo Alto, CA", "US"),
                c("Portland, OR", "US"), c("Portland, Oregon", "US"), c("Boise, ID", "US"),
                c("Springfield, IN", "-"), c("Springfield", "-"), c("Remote, IN", "-"),
                // traps
                c("Georgia", "-"), c("Tbilisi, Georgia", "-"), c("Atlanta, Georgia", "US"),
                c("Georgia, United States", "US"), c("Paris", "FR"), c("Paris, France", "FR"),
                c("Paris, TX", "US"), c("London, ON", "CA"), c("London, Ontario", "CA"), c("London, Canada", "CA"),
                c("Perth", "-"), c("Perth, Scotland", "GB"), c("Perth, WA", "AU"), c("Perth, Australia", "AU"),
                c("Sydney", "AU"), c("Sydney, NSW", "AU"), c("Sydney, NS", "CA"), c("Sydney, Nova Scotia", "CA"),
                c("Dublin", "IE"), c("Dublin, Ireland", "IE"), c("Dublin, CA", "US"), c("Dublin, OH", "US"),
                c("Toronto, ON, CA", "CA"), c("Toronto, ON", "CA"), c("Toronto", "CA"), c("Toronto, Canada", "CA"),
                c("Vancouver, BC", "CA"), c("Vancouver, WA", "US"), c("Vancouver", "CA"), c("Vancouver, CA", "-"),
                c("Victoria", "-"), c("Victoria, BC", "CA"), c("Victoria, Australia", "AU"), c("Melbourne, VIC", "AU"),
                c("Melbourne, FL", "US"), c("Montreal, QC", "CA"), c("Montréal, Québec", "CA"), c("Calgary, AB", "CA"),
                c("Los Angeles, CA", "US"), c("San Francisco, CA", "US"), c("Mountain View, CA, USA", "US"),
                c("Seattle, WA, United States", "US"), c("Seattle, Canada", "-"), c("Paris, Texas, France", "-"),
                // other countries
                c("Bengaluru", "IN"), c("Bangalore, India", "IN"), c("Bengaluru, KA", "IN"), c("Hyderabad", "IN"),
                c("Mumbai, Maharashtra", "IN"), c("Gurugram", "IN"), c("New Delhi", "IN"), c("Pune, IN", "IN"),
                c("Tel Aviv", "IL"), c("Tel Aviv, IL", "IL"), c("Berlin, DE", "DE"), c("Amsterdam, NL", "NL"),
                c("Stockholm", "SE"), c("Tokyo, Japan", "JP"), c("Singapore, SG", "SG"), c("Manchester, UK", "GB"),
                c("Manchester, NH", "US"), c("Edinburgh, Scotland", "GB"), c("Brisbane, QLD", "AU"),
                // round 5d: accent folding and added places
                c("São Paulo", "BR"), c("Sao Paulo", "BR"), c("SÃO PAULO, Brazil", "BR"), c("Rio de Janeiro", "BR"),
                c("Delhi NCR", "IN"), c("NCR", "IN"), c("Greater Noida", "IN"), c("Mexico City", "MX"),
                c("Mexico City, Mexico", "MX"), c("CDMX", "MX"), c("Guadalajara", "MX"), c("Monterrey", "MX"),
                c("Zürich, Switzerland", "CH"), c("Málaga, Spain", "ES"), c("Montréal", "CA"), c("Düsseldorf", "DE"),
                c("Ahmedabad", "IN"), c("Kochi", "IN"), c("Lyon", "FR"), c("Utrecht", "NL"), c("Cardiff", "GB"),
                c("Kyoto", "JP"), c("Curitiba", "BR"), c("Orlando, FL", "US"), c("Charlotte, NC", "US"),
                // a state or province code that is also another country's code needs a known place beside it
                c("Lima, PE", "-"), c("Bratislava, SK", "-"), c("Buenos Aires, AR", "-"), c("Casablanca, MA", "-"),
                c("Bogota, CO", "-"), c("Medellin, CO", "-"), c("Tirana, AL", "-"),
                c("Chisinau, MD", "-"), c("Tunis, TN", "-"), c("Jakarta, ID", "-"), c("Lagos, LA", "-"),
                c("Podgorica, ME", "-"), c("Panama City, PA", "-"), c("Valletta, MT", "-"), c("Panaji, GA", "-"),
                c("Springfield, IL", "-"), c("Remote, MA", "-"), c("Unknown City, WA", "-"),
                c("Chicago, IL", "US"), c("Haifa, IL", "IL"), c("Calgary, AB", "CA"), c("Saskatoon, SK", "CA"),
                c("Perth, WA", "AU"), c("Seattle, WA", "US"), c("Lima, Peru", "-"), c("Berlin, DE", "DE"),
                c("Mumbai, IN", "IN"), c("Indiana, IN", "US"), c("Denver, CO", "US"), c("Boston, MA", "US"),
                c("Toronto, NL", "CA"), c("Boise, ID", "US"), c("Atlanta, GA", "US"), c("Seattle, WA, CA", "US"),
                // several locations
                c("Seattle, WA; New York, NY", "US"), c("Seattle, WA | Austin, TX", "US"), c("Seattle, WA / Remote", "-"),
                c("Seattle, WA or New York, NY", "US"), c("Toronto, ON; Vancouver, BC", "CA"),
                c("Toronto, ON; Seattle, WA", "-"), c("London; Dublin", "-"), c("London, UK; Manchester, UK", "GB"),
                c("Seattle, WA; Remote", "-"), c("Remote - US; Remote - Canada", "-"),
                c("Sydney; Melbourne", "AU"), c("Sydney or Melbourne", "AU"), c("St. John's, NL", "-"), c("Bengaluru; Hyderabad", "IN"), c("Paris, FR; Berlin, DE", "-"));
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("corpus")
    void resolvesEveryCorpusEntry(String location, String expected) {
        Optional<String> got = CountryResolver.resolve(location);
        assertThat(got).as(location).isEqualTo(expected.equals("-") ? Optional.empty() : Optional.of(expected));
    }

    @Test
    void theCorpusHasAtLeastEightyCasesAndEveryResolvedCountryRequiredForPay() {
        List<Arguments> all = corpus().toList();
        assertThat(all.size()).isGreaterThanOrEqualTo(80);
        assertThat(all.stream().map(a -> a.get()[1]).distinct().toList()).contains("CA", "AU", "US", "GB", "IN", "-");
    }

    @Test
    void nullIsEmpty() {
        assertThat(CountryResolver.resolve(null)).isEmpty();
    }

    @Test
    void aHostileMegabyteLocationIsLinear() {
        String hostile = "Seattle, ".repeat(120_000);
        assertThat(org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                java.time.Duration.ofMillis(2000), () -> CountryResolver.resolve(hostile))).isNotNull();
    }

    private static void linear(String hostile) {
        assertThat(hostile.length()).isGreaterThanOrEqualTo(1_000_000);
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                java.time.Duration.ofMillis(2000), () -> CountryResolver.resolve(hostile));
    }

    @Test
    void everyKindOfHostileMegabyteIsCheap() {
        linear(" ".repeat(1_000_000) + "x");
        linear("\t".repeat(1_000_000) + "x");
        linear(",".repeat(1_000_000));
        linear(";".repeat(1_000_000));
        linear("a, ".repeat(400_000));
        linear("e\u0301".repeat(500_000));
        linear(" or ".repeat(250_000));
        linear(" / ".repeat(340_000));
        linear("or".repeat(500_000));
    }

    @Test
    void theCapIsAtAThousandCharactersAndTheSameTextBelowItStillResolves() {
        assertThat(CountryResolver.MAX_LOCATION).isEqualTo(1_000);
        String place = "Seattle, WA";
        assertThat(CountryResolver.resolve(place + " ".repeat(1_000 - place.length()))).contains("US");
        assertThat(CountryResolver.resolve(place + " ".repeat(1_000 - place.length() + 1))).isEmpty();
    }

    @Test
    void theSplittersMatchWhatTheOldPatternsDid() {
        assertThat(CountryResolver.resolve("Seattle, WA ; New York, NY ;")).contains("US");
        assertThat(CountryResolver.resolve("Seattle, WA\nNew York, NY")).contains("US");
        assertThat(CountryResolver.resolve("Seattle, WA OR New York, NY")).contains("US");
        assertThat(CountryResolver.resolve("Toronto, ON / Calgary, AB")).contains("CA");
        assertThat(CountryResolver.resolve("Tokyo - Japan")).contains("JP");
        assertThat(CountryResolver.resolve("Tokyo (Japan)")).contains("JP");
    }

    private static Arguments all(String location, String... expected) {
        return Arguments.of(location, Set.of(expected));
    }

    static Stream<Arguments> everyCountryCorpus() {
        return Stream.of(
                all("Europe"), all("Warsaw", "PL"), all("Barcelona", "ES"), all("San Francisco Bay Area", "US"),
                all("Remote - Canada: Select locations", "CA"), all("Remote - US: Select locations", "US"),
                all("Remote, Canada; Remote, United States", "CA", "US"), all("US / Canada", "US", "CA"),
                all("US-SF", "US"),
                all("Atlanta, GA - Remote; Denver, CO - Hybrid; New York, NY - Hybrid; San Francisco, CA - Hybrid; "
                        + "Toronto, Ontario - Remote", "US", "CA"),
                all("San Francisco, CA, New York, NY, Portland, OR, or Remote within Canada or United States", "US", "CA"),
                all("Dublin; Toronto, ON, Canada", "IE", "CA"), all("Bellevue, WA; Menlo Park, CA; New York, NY", "US"),
                all("Doha, Qatar ; Dubai, UAE; London, UK", "QA", "AE", "GB"),
                all("CA - San Francisco; WA - Seattle; NY - New York City", "US"),
                all("Austin Domain 11 - HomeAway", "US"), all("Washington - Seattle Campus", "US"),
                all("USA - Illinois - Chicago; Austin Domain 11 - HomeAway; Washington - Seattle Campus", "US"),
                all("UK - London; Czech Republic - Prague; United Kingdom", "GB", "CZ"),
                all("Remote"), all(""), all("   "), all(null),
                all("Bengaluru; Hyderabad; Mumbai; Pune; Delhi; Gurgaon; Chennai", "IN"));
    }

    @ParameterizedTest
    @MethodSource("everyCountryCorpus")
    void resolveAllNamesEveryCountryAndNothingElse(String location, Set<String> expected) {
        assertThat(CountryResolver.resolveAll(location)).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void resolveAllDeduplicatesKeepsFirstAppearanceOrderAndCoversTheSingleAnswer() {
        assertThat(CountryResolver.resolveAll("Toronto; Seattle, WA; Vancouver; New York, NY")).containsExactly("CA", "US");
        for (String location : List.of("Seattle, WA", "London, ON", "Berlin, Germany", "Tokyo - Japan")) {
            assertThat(CountryResolver.resolveAll(location)).containsAnyElementsOf(CountryResolver.resolve(location).stream().toList());
        }
    }

    @Test
    void resolveAllHostileInputIsCheap() {
        assertThat(CountryResolver.resolveAll("a - ".repeat(400_000))).isEmpty();
        assertThat(CountryResolver.resolveAll("Seattle, WA".repeat(200))).isEmpty(); // over the cap
    }
}
