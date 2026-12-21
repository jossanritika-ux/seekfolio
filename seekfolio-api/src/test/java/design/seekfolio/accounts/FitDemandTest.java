package design.seekfolio.accounts;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import design.seekfolio.shared.CrawlRequests.Demand;
import design.seekfolio.shared.EmergencyFetch.Place;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Titles and places read from the shape the app saves (a copy of it is in the fixtures), and nothing else. */
class FitDemandTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ObjectNode saved() throws IOException {
        try (InputStream in = FitDemandTest.class.getResourceAsStream("/fixtures/fit-rules-saved.json")) {
            return (ObjectNode) MAPPER.readTree(in);
        }
    }

    private static JsonNode json(String text) throws IOException {
        return MAPPER.readTree(text);
    }

    @Test
    void theTickedTitlesAndTheChosenPlaceAreRead() throws IOException {
        Demand demand = FitDemand.from(saved());

        assertThat(demand.titles()).containsExactlyInAnyOrder("Product Designer", "UX Designer");
        assertThat(demand.places()).containsExactly(new Place("US", "Washington", "Seattle"));
    }

    @Test
    void noCountryMeansAnywhere() throws IOException {
        ObjectNode rules = saved();
        rules.put("country", "").put("region", "").put("city", "");

        assertThat(FitDemand.from(rules).places()).isEmpty();
    }

    @Test
    void aCountryAloneIsAPlaceWithNoRegionOrCity() throws IOException {
        ObjectNode rules = saved();
        rules.put("country", "de").put("region", "").put("city", "");

        assertThat(FitDemand.from(rules).places()).containsExactly(new Place("DE", null, null));
    }

    @Test
    void salaryLevelAndTheOtherRulesLeaveTheDemandAndItsFingerprintUnchanged() throws IOException {
        Demand before = FitDemand.from(saved());
        ObjectNode changed = saved();
        changed.put("salary", "$90,000").put("level", "Junior").put("exp", "1 year").put("h1b", true).put("confirmed", false);
        ((ObjectNode) changed.get("skills")).put("Prototyping", true);

        Demand after = FitDemand.from(changed);

        assertThat(after).isEqualTo(before);
        assertThat(after.fingerprint()).isEqualTo(before.fingerprint());
    }

    @Test
    void aChangedTitleOrPlaceChangesTheFingerprint() throws IOException {
        ObjectNode otherTitle = saved();
        ((ObjectNode) otherTitle.get("titles")).put("Design Consultant", true);
        ObjectNode otherPlace = saved();
        otherPlace.put("city", "Tacoma");

        assertThat(FitDemand.from(otherTitle).fingerprint()).isNotEqualTo(FitDemand.from(saved()).fingerprint());
        assertThat(FitDemand.from(otherPlace).fingerprint()).isNotEqualTo(FitDemand.from(saved()).fingerprint());
    }

    @Test
    void noTitleTickedIsAnEmptyDemand() throws IOException {
        assertThat(FitDemand.from(json("{\"titles\":{\"Product Designer\":false}}")).titles()).isEqualTo(Set.of());
    }

    @Test
    void anUnknownShapeIsUnreadable() throws IOException {
        for (String shape : List.of("[]", "\"text\"", "null", "{}", "{\"titles\":[\"Product Designer\"]}",
                "{\"titles\":{\"Product Designer\":\"yes\"}}", "{\"titles\":{},\"country\":7}",
                "{\"titles\":{},\"city\":[\"Seattle\"]}")) {
            assertThatThrownBy(() -> FitDemand.from(json(shape))).as(shape).isInstanceOf(UnreadableFitRulesException.class);
        }
        assertThatThrownBy(() -> FitDemand.from(null)).isInstanceOf(UnreadableFitRulesException.class);
    }
}
