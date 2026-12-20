package design.seekfolio.ingest;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Mirrors the ABROAD and US patterns and the rule {@code ABROAD && !US} in live.js. */
class LocationClassifierTest {

    // One entry per alternative of the ABROAD pattern; a broken alternative must fail its own case.
    static List<String> abroadPlaces() {
        return List.of("London", "Vancouver", "Toronto", "Montreal", "Canada", "Tel Aviv", "Israel",
                "Stockholm", "Sweden", "Dublin", "Ireland", "Paris", "France", "Berlin", "Germany",
                "Amsterdam", "Tokyo", "Japan", "Singapore", "Sydney", "Australia", "India", "Bangalore",
                "Bengaluru", "Mexico", "Brazil", "São Paulo", "Sao Paulo", "United Kingdom", "UK",
                "Remote, UK", "Europe", "EMEA", "APAC");
    }

    // One entry per alternative of the US pattern.
    static List<String> usMarkers() {
        return List.of("United States", "California", "Illinois", "Washington", "Texas", "Colorado",
                "Georgia", "Massachusetts", "USA", "US", "New York", "San Francisco", "Seattle",
                "Los Angeles", "Chicago", "Boston", "Austin");
    }

    static List<String> stateAbbreviations() {
        return List.of("AL", "AZ", "CA", "CO", "CT", "DC", "FL", "GA", "IL", "MA", "MD", "MI", "MN", "NC",
                "NJ", "NY", "OH", "OR", "PA", "TN", "TX", "UT", "VA", "WA");
    }

    @ParameterizedTest
    @MethodSource("abroadPlaces")
    void treatsEachAbroadPlaceListedAloneAsForeign(String place) {
        assertThat(LocationClassifier.isForeignOnly(place)).as(place).isTrue();
    }

    @ParameterizedTest
    @MethodSource("usMarkers")
    void treatsEachUsMarkerAsDomesticEvenBesideAnAbroadPlace(String marker) {
        assertThat(LocationClassifier.isForeignOnly("London; " + marker)).as(marker).isFalse();
    }

    @ParameterizedTest
    @MethodSource("stateAbbreviations")
    void treatsUsStateAbbreviationAsDomestic(String state) {
        assertThat(LocationClassifier.isForeignOnly("Toronto, " + state)).as(state).isFalse();
        assertThat(LocationClassifier.isForeignOnly("Toronto," + state)).as(state).isFalse();
    }

    @Test
    void doesNotTreatAnUnlistedAbbreviationAsAUsState() {
        assertThat(LocationClassifier.isForeignOnly("Toronto, ZZ")).isTrue();
    }

    @Test
    void treatsLondonOnlyAsForeign() {
        assertThat(LocationClassifier.isForeignOnly("London, United Kingdom")).isTrue();
    }

    @Test
    void treatsUsAndAbroadAsDomestic() {
        assertThat(LocationClassifier.isForeignOnly("Seattle, WA; London, United Kingdom")).isFalse();
    }

    @Test
    void treatsPlainUsLocationAsDomestic() {
        assertThat(LocationClassifier.isForeignOnly("Seattle, WA")).isFalse();
    }

    @Test
    void matchesCaseInsensitivelyIncludingNonAsciiLetters() {
        assertThat(LocationClassifier.isForeignOnly("LONDON")).isTrue();
        assertThat(LocationClassifier.isForeignOnly("SÃO PAULO")).isTrue();
        assertThat(LocationClassifier.isForeignOnly("london, ny")).isFalse();
    }

    @Test
    void wordBoundariesKeepUkAndUsFromMatchingInsideWords() {
        assertThat(LocationClassifier.isForeignOnly("Bukit Timah")).isFalse();
        assertThat(LocationClassifier.isForeignOnly("Remote, UK")).isTrue();
        assertThat(LocationClassifier.isForeignOnly("Paris, Houston")).isTrue(); // "us" inside Houston is not US
    }

    @Test
    void nullAndEmptyAreNotForeign() {
        assertThat(LocationClassifier.isForeignOnly(null)).isFalse();
        assertThat(LocationClassifier.isForeignOnly("")).isFalse();
    }
}
