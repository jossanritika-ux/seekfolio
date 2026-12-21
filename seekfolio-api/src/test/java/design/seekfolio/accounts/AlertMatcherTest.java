package design.seekfolio.accounts;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import design.seekfolio.accounts.SavedSearch.Filters;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Place;
import design.seekfolio.shared.TitleFamilies;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which jobs a saved search finds, field by field and together, with the rules the Jobs page uses. The
 * family rule is the crawl's; here it is a stand-in with the shipped design and tech expressions, so the test
 * checks that the matcher asks it, not what the expressions say (that is {@code JobFamiliesTest}).
 */
class AlertMatcherTest {

    private static final TitleFamilies FAMILIES = (family, title) -> {
        String t = title == null ? "null" : title.toLowerCase();
        return switch (family) {
            case "design" -> t.contains("design") && !t.contains("engineer");
            case "tech" -> t.contains("engineer");
            default -> false;
        };
    };

    private final AlertMatcher matcher = new AlertMatcher(FAMILIES);

    private static final Place SEATTLE = new Place("US", "Washington", "Seattle");
    private static final Place AUSTIN = new Place("US", "Texas", "Austin");
    private static final Place BERLIN = new Place("DE", "Berlin", "Berlin");
    private static final Place LONDON = new Place("GB", "England", "London");

    private static Filters filters(Map<String, Object> fields) {
        return new Filters(list(fields, "titles"), list(fields, "families"), list(fields, "countries"),
                list(fields, "regions"), list(fields, "cities"), (String) fields.get("workMode"),
                fields.get("minPay") == null ? null : new BigDecimal(fields.get("minPay").toString()));
    }

    @SuppressWarnings("unchecked")
    private static List<String> list(Map<String, Object> fields, String key) {
        return (List<String>) fields.getOrDefault(key, List.of());
    }

    private boolean matches(Map<String, Object> fields, Job job) {
        return matcher.matches(new SavedSearch(UUID.randomUUID(), "s", filters(fields), Instant.EPOCH), job);
    }

    @Test
    void aSearchWithNoFiltersMatchesEveryJobAsThePageShowsEverythingWithNoneSelected() {
        assertThat(matches(Map.of(), AlertJobs.job().build())).isTrue();
    }

    // ---- titles -----------------------------------------------------------------------------------

    @Test
    void aTitleChipIsACaseInsensitiveSubstringAndAnyChipWillDo() {
        Job job = AlertJobs.job().title("Senior Product Designer, Growth").build();

        assertThat(matches(Map.of("titles", List.of("product designer")), job)).isTrue();
        assertThat(matches(Map.of("titles", List.of("GROWTH")), job)).isTrue();
        assertThat(matches(Map.of("titles", List.of("Writer", "Designer")), job)).isTrue();
        assertThat(matches(Map.of("titles", List.of("Writer", "Engineer")), job)).isFalse();
    }

    @Test
    void theSoftwareEngineerAndManagerChipsUseTheirOwnExpressionsAsThePageDoes() {
        assertThat(matches(Map.of("titles", List.of("Software Engineer")),
                AlertJobs.job().title("Senior Software Developer").build())).isTrue();
        assertThat(matches(Map.of("titles", List.of("Software Engineer")),
                AlertJobs.job().title("Product Designer").build())).isFalse();
        assertThat(matches(Map.of("titles", List.of("Manager")),
                AlertJobs.job().title("Engineering MANAGER").build())).isTrue();
        // \b: "Management" is not "manager".
        assertThat(matches(Map.of("titles", List.of("Manager")),
                AlertJobs.job().title("Management Consultant").build())).isFalse();
    }

    // ---- families ---------------------------------------------------------------------------------

    @Test
    void aFamilyIsTheCrawlsRuleForThatFamilyAndAnyFamilyWillDo() {
        Job designer = AlertJobs.job().title("Product Designer").build();
        Job engineer = AlertJobs.job().title("Staff Engineer").build();

        assertThat(matches(Map.of("families", List.of("design")), designer)).isTrue();
        assertThat(matches(Map.of("families", List.of("design")), engineer)).isFalse();
        assertThat(matches(Map.of("families", List.of("design", "tech")), engineer)).isTrue();
        assertThat(matches(Map.of("families", List.of("sales")), designer)).isFalse();
    }

    // ---- places -----------------------------------------------------------------------------------

    @Test
    void aCountryIsOneOfTheJobsCountries() {
        Job seattle = AlertJobs.job().build();
        Job both = AlertJobs.job().countries(List.of("US", "CA"), SEATTLE, new Place("CA", "Ontario", "Toronto")).build();

        assertThat(matches(Map.of("countries", List.of("US")), seattle)).isTrue();
        assertThat(matches(Map.of("countries", List.of("us")), seattle)).isTrue();
        assertThat(matches(Map.of("countries", List.of("CA")), seattle)).isFalse();
        assertThat(matches(Map.of("countries", List.of("DE", "CA")), both)).isTrue();
    }

    @Test
    void aJobWithNoCountryNeverPassesACountryFilter() {
        Job nowhere = AlertJobs.job().places(null).build();

        assertThat(matches(Map.of("countries", List.of("US")), nowhere)).isFalse();
        assertThat(matches(Map.of("titles", List.of("designer")), nowhere)).isTrue();
    }

    @Test
    void aRegionAndACityMustBelongToOnePlaceOfTheJobTogetherWithTheCountry() {
        Job twoPlaces = AlertJobs.job().places("US", SEATTLE, AUSTIN).build();

        assertThat(matches(Map.of("countries", List.of("US"), "regions", List.of("washington")), twoPlaces)).isTrue();
        assertThat(matches(Map.of("countries", List.of("US"), "cities", List.of("AUSTIN")), twoPlaces)).isTrue();
        assertThat(matches(Map.of("countries", List.of("US"), "regions", List.of("Washington"), "cities", List.of("Seattle")),
                twoPlaces)).isTrue();
        // Washington and Austin are each in the job, but not in the same place.
        assertThat(matches(Map.of("countries", List.of("US"), "regions", List.of("Washington"), "cities", List.of("Austin")),
                twoPlaces)).isFalse();
        assertThat(matches(Map.of("countries", List.of("US"), "regions", List.of("Oregon")), twoPlaces)).isFalse();
    }

    @Test
    void aPlaceFilterNeedsStructuredPlacesSoACountryOnlyJobNeverPassesARegion() {
        Job countryOnly = AlertJobs.job().places("US").build();

        assertThat(matches(Map.of("countries", List.of("US")), countryOnly)).isTrue();
        assertThat(matches(Map.of("countries", List.of("US"), "regions", List.of("Washington")), countryOnly)).isFalse();
        assertThat(matches(Map.of("cities", List.of("Seattle")), countryOnly)).isFalse();
    }

    @Test
    void theCountryOfTheRegionMustBeOneOfTheSearchedCountries() {
        Job berlin = AlertJobs.job().places("DE", BERLIN).build();

        assertThat(matches(Map.of("countries", List.of("US"), "cities", List.of("Berlin")), berlin)).isFalse();
        assertThat(matches(Map.of("countries", List.of("DE"), "cities", List.of("Berlin")), berlin)).isTrue();
        assertThat(matches(Map.of("countries", List.of("US", "GB"), "regions", List.of("England")),
                AlertJobs.job().places("GB", LONDON).build())).isTrue();
    }

    // ---- work mode --------------------------------------------------------------------------------

    @Test
    void aWorkModeIsReadFromTheLocationAndTheWorkplaceText() {
        Job remote = AlertJobs.job().location("Remote - US").workplace("remote").build();
        Job hybrid = AlertJobs.job().location("Seattle").workplace("Hybrid").build();
        Job onsite = AlertJobs.job().location("Seattle").workplace("on-site").build();
        Job onsiteSpelledOut = AlertJobs.job().location("Seattle").workplace("On site").build();
        Job unstated = AlertJobs.job().location("Seattle").workplace(null).build();

        assertThat(matches(Map.of("workMode", "remote"), remote)).isTrue();
        assertThat(matches(Map.of("workMode", "remote"), hybrid)).isFalse();
        assertThat(matches(Map.of("workMode", "hybrid"), hybrid)).isTrue();
        assertThat(matches(Map.of("workMode", "onsite"), onsite)).isTrue();
        assertThat(matches(Map.of("workMode", "onsite"), onsiteSpelledOut)).isFalse();
        assertThat(matches(Map.of("workMode", "onsite"), unstated)).isFalse();
        assertThat(matches(Map.of("workMode", "remote"), AlertJobs.job().location("Remote").workplace("hybrid").build())).isTrue();
    }

    // ---- pay --------------------------------------------------------------------------------------

    @Test
    void aPayFloorIsMetByAStatedYearlyUsdRangeThatReachesIt() {
        Job paid = AlertJobs.job().salary(120_000, 160_000, "USD", PayPeriod.YEAR).build();

        assertThat(matches(Map.of("minPay", 150_000), paid)).isTrue();
        assertThat(matches(Map.of("minPay", 160_000), paid)).isTrue();
        assertThat(matches(Map.of("minPay", 160_001), paid)).isFalse();
    }

    @Test
    void aJobWithNoStatedPayOrPayThatCannotBeComparedDoesNotMeetAPayFloor() {
        assertThat(matches(Map.of("minPay", 100_000), AlertJobs.job().build())).isFalse();
        assertThat(matches(Map.of("minPay", 100_000),
                AlertJobs.job().salary(200_000, 300_000, "EUR", PayPeriod.YEAR).build())).isFalse();
        assertThat(matches(Map.of("minPay", 100_000),
                AlertJobs.job().salary(100, 200, "USD", PayPeriod.HOUR).build())).isFalse();
    }

    // ---- together ---------------------------------------------------------------------------------

    @Test
    void everyFieldASearchSetsMustMatch() {
        Job job = AlertJobs.job().title("Senior Product Designer").workplace("remote").location("Remote - Seattle")
                .salary(150_000, 190_000, "USD", PayPeriod.YEAR).build();
        Map<String, Object> all = Map.of("titles", List.of("designer"), "families", List.of("design"),
                "countries", List.of("US"), "regions", List.of("Washington"), "cities", List.of("Seattle"),
                "workMode", "remote", "minPay", 140_000);

        assertThat(matches(all, job)).isTrue();
        assertThat(matches(with(all, "minPay", 200_000), job)).isFalse();
        assertThat(matches(with(all, "workMode", "onsite"), job)).isFalse();
        assertThat(matches(with(all, "cities", List.of("Tacoma")), job)).isFalse();
        assertThat(matches(with(all, "families", List.of("tech")), job)).isFalse();
        assertThat(matches(with(all, "titles", List.of("writer")), job)).isFalse();
    }

    @Test
    void aJobPassesWhenAnyOfTheSearchesMatchesIt() {
        Job job = AlertJobs.job().title("Product Designer").build();
        SavedSearch writers = new SavedSearch(UUID.randomUUID(), "w", filters(Map.of("titles", List.of("writer"))), Instant.EPOCH);
        SavedSearch designers = new SavedSearch(UUID.randomUUID(), "d", filters(Map.of("titles", List.of("designer"))), Instant.EPOCH);

        assertThat(matcher.matchesAny(List.of(writers), job)).isFalse();
        assertThat(matcher.matchesAny(List.of(writers, designers), job)).isTrue();
        assertThat(matcher.matchesAny(List.of(), job)).isFalse();
    }

    // ---- hostile values ---------------------------------------------------------------------------

    @Test
    void filterValuesAreNeverPatternsSoRegexMetacharactersMatchOnlyThemselves() {
        Job job = AlertJobs.job().title("C++ Engineer (Platform)").build();

        assertThat(matches(Map.of("titles", List.of("C++")), job)).isTrue();
        assertThat(matches(Map.of("titles", List.of("(Platform)")), job)).isTrue();
        assertThat(matches(Map.of("titles", List.of(".*")), job)).isFalse();
        assertThat(matches(Map.of("titles", List.of("^C")), job)).isFalse();
        assertThat(matches(Map.of("cities", List.of(".*"), "countries", List.of("US")), AlertJobs.job().build())).isFalse();
    }

    @Test
    void aValueThatWouldHangARegexEngineCostsOneSubstringSearch() {
        String bomb = "(a+)+$" + "a".repeat(5_000) + "!";
        Job job = AlertJobs.job().title("a".repeat(5_000) + "!").build();

        long start = System.nanoTime();
        boolean matched = matches(Map.of("titles", List.of(bomb)), job);

        assertThat(matched).isFalse();
        assertThat((System.nanoTime() - start) / 1_000_000).as("milliseconds").isLessThan(1_000);
    }

    @Test
    void nullAndOddFieldsOfAJobNeverBreakTheMatch() {
        Job odd = AlertJobs.job().title(null).location(null).workplace(null).places(null).build();

        assertThat(matches(Map.of("titles", List.of("x")), odd)).isFalse();
        assertThat(matches(Map.of("families", List.of("design")), odd)).isFalse();
        assertThat(matches(Map.of("workMode", "remote"), odd)).isFalse();
        assertThat(matches(Map.of("countries", List.of("US")), odd)).isFalse();
    }

    @Test
    void textWithNulAndLineBreaksIsJustText() {
        Job job = AlertJobs.job().title("Designer\u0000\r\n<script>").build();

        assertThat(matches(Map.of("titles", List.of("<script>")), job)).isTrue();
        assertThat(matches(Map.of("titles", List.of("a\u0000b")), job)).isFalse();
    }

    private static Map<String, Object> with(Map<String, Object> base, String key, Object value) {
        java.util.HashMap<String, Object> copy = new java.util.HashMap<>(base);
        copy.put(key, value);
        return copy;
    }
}
