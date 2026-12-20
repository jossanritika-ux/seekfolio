package design.seekfolio.ingest;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.Stream;

import design.seekfolio.jobs.Place;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The places feed the cascading Country, State/region and City filters. Every example the owner gave is a
 * row; the rest pin the collision traps and the rule that the countries of the places are the job's countries.
 */
class PlaceResolverTest {

    private static Place p(String country, String region, String city) {
        return new Place(country, region, city);
    }

    private static Arguments row(String location, Place... expected) {
        return Arguments.of(location, List.of(expected));
    }

    static Stream<Arguments> examples() {
        return Stream.of(
                row("Seattle, WA", p("US", "Washington", "Seattle")),
                row("CA - San Francisco", p("US", "California", "San Francisco")),
                row("USA - Illinois - Chicago", p("US", "Illinois", "Chicago")),
                row("Washington - Seattle Campus", p("US", "Washington", "Seattle")),
                row("Toronto, Ontario - Remote", p("CA", "Ontario", "Toronto")),
                row("Toronto, ON, Canada", p("CA", "Ontario", "Toronto")),
                row("UK - London", p("GB", null, "London")),
                row("Dublin", p("IE", null, "Dublin")),
                row("Warsaw", p("PL", null, "Warsaw")),
                row("San Francisco Bay Area", p("US", "California", "San Francisco Bay Area")),
                row("Remote - Canada: Select locations", p("CA", null, null)),
                row("Remote - US: Select locations", p("US", null, null)),
                row("US / Canada", p("US", null, null), p("CA", null, null)),
                row("Atlanta, GA - Remote; Denver, CO - Hybrid; New York, NY - Hybrid",
                        p("US", "Georgia", "Atlanta"), p("US", "Colorado", "Denver"), p("US", "New York", "New York")),
                row("Europe"),
                row(""),
                row("   "),
                row(null));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("examples")
    void readsTheOwnersExamples(String location, List<Place> expected) {
        assertThat(PlaceResolver.resolvePlaces(location)).containsExactlyElementsOf(expected);
    }

    static Stream<Arguments> more() {
        return Stream.of(
                row("Washington, DC", p("US", "District of Columbia", "Washington")),
                row("Washington, D.C.", p("US", "District of Columbia", "Washington")),
                row("Seattle", p("US", "Washington", "Seattle")),
                row("Portland, ME", p("US", "Maine", "Portland")),
                row("Springfield, IL", p("US", "Illinois", "Springfield")),
                row("Atlanta, Georgia", p("US", "Georgia", "Atlanta")),
                row("Washington", p("US", "Washington", null)),
                row("New York", p("US", "New York", null)),
                row("Vancouver, BC", p("CA", "British Columbia", "Vancouver")),
                row("London, ON", p("CA", "Ontario", "London")),
                row("Perth, WA", p("AU", null, "Perth")),
                row("Berlin, Germany", p("DE", null, "Berlin")),
                row("Austin Domain 11, TX", p("US", "Texas", "Austin")),
                row("Seattle HQ", p("US", "Washington", "Seattle")),
                row("Hybrid - Boston Office", p("US", "Massachusetts", "Boston")),
                row("Seattle, WA; Seattle, WA; seattle, wa", p("US", "Washington", "Seattle")),
                row("Seattle, WA; Remote - US", p("US", "Washington", "Seattle")),
                row("Remote", new Place[0]));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("more")
    void readsTheCollisionTrapsAndVariants(String location, List<Place> expected) {
        assertThat(PlaceResolver.resolvePlaces(location)).containsExactlyElementsOf(expected);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "AL", "AK", "AZ", "AR", "CA", "CO", "CT", "DE", "FL", "GA", "HI", "ID", "IL", "IN", "IA", "KS", "KY", "LA",
            "ME", "MD", "MA", "MI", "MN", "MS", "MO", "MT", "NE", "NV", "NH", "NJ", "NM", "NY", "NC", "ND", "OH", "OK",
            "OR", "PA", "RI", "SC", "SD", "TN", "TX", "UT", "VT", "VA", "WA", "WV", "WI", "WY", "DC"})
    void everyUsStateAndDcIsKnownByCodeAndByNameInAnyCase(String code) {
        String name = new java.util.ArrayList<>(PlaceResolver.resolvePlaces("Atlanta, " + code)).get(0).region();

        assertThat(name).as(code).isNotNull();
        assertThat(PlaceResolver.resolvePlaces("atlanta, " + name.toUpperCase()))
                .containsExactly(p("US", name, "atlanta"));
        assertThat(PlaceResolver.resolvePlaces("Atlanta, " + name.toLowerCase()))
                .containsExactly(p("US", name, "Atlanta"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"AB", "BC", "MB", "NB", "NL", "NS", "NT", "NU", "ON", "PE", "QC", "SK", "YT"})
    void everyCanadianProvinceAndTerritoryIsKnownByCodeAndByNameInAnyCase(String code) {
        List<Place> byCode = PlaceResolver.resolvePlaces("Toronto, " + code + ", Canada");
        assertThat(byCode).hasSize(1);
        String name = byCode.get(0).region();

        assertThat(name).as(code).isNotNull();
        assertThat(PlaceResolver.resolvePlaces("Toronto, " + name.toUpperCase() + ", Canada"))
                .containsExactly(p("CA", name, "Toronto"));
        assertThat(PlaceResolver.resolvePlaces("toronto, " + name.toLowerCase() + ", canada"))
                .containsExactly(p("CA", name, "toronto"));
    }

    @Test
    void theFullNamesAreTheEnglishOnes() {
        assertThat(PlaceResolver.resolvePlaces("Montreal, QC").get(0).region()).isEqualTo("Quebec");
        assertThat(PlaceResolver.resolvePlaces("Halifax, Nova Scotia").get(0).region()).isEqualTo("Nova Scotia");
        assertThat(PlaceResolver.resolvePlaces("St. John's, NL, Canada").get(0).region())
                .isEqualTo("Newfoundland and Labrador");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Seattle, WA", "Toronto, Ontario - Remote", "US / Canada", "Remote - Canada: Select locations",
            "Atlanta, GA - Remote; Denver, CO - Hybrid; New York, NY - Hybrid", "Europe", "Remote", "Warsaw",
            "London, United Kingdom", "Perth", "Sydney, NSW", "San Francisco, CA • New York, NY • United States",
            "Berlin; Paris; Remote - UK", "Tbilisi, Georgia", "North America; Europe", "CA - San Francisco"})
    void theCountriesOfThePlacesAreTheCountriesOfTheJob(String location) {
        assertThat(new LinkedHashSet<>(PlaceResolver.resolvePlaces(location).stream().map(Place::country).toList()))
                .isEqualTo(CountryResolver.resolveAll(location));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Seattle Campus", "Seattle HQ", "Seattle - Remote", "Hybrid - Seattle", "Seattle Office",
            "Remote Seattle", "Seattle, WA - Onsite", "Seattle Headquarters"})
    void workplaceWordsNeverReachTheCity(String location) {
        assertThat(PlaceResolver.resolvePlaces(location)).containsExactly(p("US", "Washington", "Seattle"));
    }

    @Test
    void aRemoteOnlyPlaceHasNoCity() {
        assertThat(PlaceResolver.resolvePlaces("Remote - US")).containsExactly(p("US", null, null));
    }

    @Test
    void aHostileLongLocationIsNotRead() {
        assertThat(PlaceResolver.resolvePlaces("Seattle, WA ".repeat(200))).isEmpty();
    }
}
