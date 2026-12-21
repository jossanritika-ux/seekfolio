package design.seekfolio.accounts;

import java.nio.charset.StandardCharsets;

import design.seekfolio.accounts.SavedSearch.NewSearch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What a user may save as a search, field by field, with hostile bodies. */
class SearchValidatorTest {

    private final SearchValidator validator = new SearchValidator();

    private static byte[] bytes(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static String search(String filters) {
        return "{\"name\":\"Designers\",\"filters\":" + filters + "}";
    }

    private static void assertRejected(String body, String code, int status) {
        assertThatThrownBy(() -> new SearchValidator().newSearch(bytes(body)))
                .isInstanceOfSatisfying(StateValidator.Rejected.class, e -> {
                    assertThat(e.code()).isEqualTo(code);
                    assertThat(e.status()).isEqualTo(status);
                });
    }

    @Test
    void aSearchWithEveryKnownFilterIsAcceptedAndNormalised() {
        NewSearch saved = validator.newSearch(bytes("""
                {"name":"  Seattle designers ","filters":{"titles":["Product Designer"," UX "],"families":["Design","tech"],
                 "countries":["us","de"],"regions":["Washington"],"cities":["Seattle"],"workMode":"On-Site","minPay":150000.50}}"""));

        assertThat(saved.name()).isEqualTo("Seattle designers");
        assertThat(saved.filters().titles()).containsExactly("Product Designer", "UX");
        assertThat(saved.filters().families()).containsExactly("design", "tech");
        assertThat(saved.filters().countries()).containsExactly("US", "DE");
        assertThat(saved.filters().regions()).containsExactly("Washington");
        assertThat(saved.filters().cities()).containsExactly("Seattle");
        assertThat(saved.filters().workMode()).isEqualTo("onsite");
        assertThat(saved.filters().minPay()).isEqualByComparingTo("150000.5");
    }

    @Test
    void theStoredFormCarriesOnlyTheFieldsThatAreSetAndReadsBack() {
        NewSearch saved = validator.newSearch(bytes(search("{\"titles\":[\"UX\"],\"minPay\":90000,\"cities\":null}")));

        assertThat(saved.filters().toJson().toString()).isEqualTo("{\"titles\":[\"UX\"],\"minPay\":90000}");
        assertThat(SavedSearch.Filters.fromJson(saved.filters().toJson())).isEqualTo(saved.filters());
    }

    @Test
    void repeatedEntriesAreKeptOnce() {
        NewSearch saved = validator.newSearch(bytes(search("{\"titles\":[\"UX\",\"ux\",\"UX \"]}")));

        assertThat(saved.filters().titles()).containsExactly("UX");
    }

    @Test
    void aSearchThatSaysNothingIsRefusedBecauseItWouldAlertOnEveryJob() {
        assertRejected(search("{}"), "invalid", 400);
        assertRejected(search("{\"titles\":[],\"minPay\":0}"), "invalid", 400);
    }

    @Test
    void unknownFieldsAreRefusedAtBothLevels() {
        assertRejected("{\"name\":\"a\",\"filters\":{\"titles\":[\"x\"]},\"userId\":\"1\"}", "invalid", 400);
        assertRejected(search("{\"titles\":[\"x\"],\"signals\":[\"Figma\"]}"), "invalid", 400);
        assertRejected(search("{\"__proto__\":{},\"titles\":[\"x\"]}"), "invalid", 400);
    }

    @Test
    void theNameIsRequiredShortAndPlain() {
        assertRejected("{\"filters\":{\"titles\":[\"x\"]}}", "invalid", 400);
        assertRejected("{\"name\":\"   \",\"filters\":{\"titles\":[\"x\"]}}", "invalid", 400);
        assertRejected("{\"name\":7,\"filters\":{\"titles\":[\"x\"]}}", "invalid", 400);
        assertRejected("{\"name\":\"" + "n".repeat(101) + "\",\"filters\":{\"titles\":[\"x\"]}}", "invalid", 400);
        assertRejected("{\"name\":\"a\\nb\",\"filters\":{\"titles\":[\"x\"]}}", "invalid", 400);
        assertRejected("{\"name\":\"a\\u0000b\",\"filters\":{\"titles\":[\"x\"]}}", "invalid", 400);
        assertThat(validator.newSearch(bytes("{\"name\":\"" + "n".repeat(100) + "\",\"filters\":{\"titles\":[\"x\"]}}")).name())
                .hasSize(100);
    }

    @Test
    void filtersMustBeAnObject() {
        assertRejected("{\"name\":\"a\",\"filters\":[\"x\"]}", "invalid", 400);
        assertRejected("{\"name\":\"a\",\"filters\":\"x\"}", "invalid", 400);
        assertRejected("{\"name\":\"a\"}", "invalid", 400);
    }

    @Test
    void aListIsAtMostTwentyShortNonBlankStrings() {
        String twenty = "\"a\",\"b\",\"c\",\"d\",\"e\",\"f\",\"g\",\"h\",\"i\",\"j\",\"k\",\"l\",\"m\",\"n\",\"o\",\"p\",\"q\",\"r\",\"s\",\"t\"";
        assertThat(validator.newSearch(bytes(search("{\"titles\":[" + twenty + "]}"))).filters().titles()).hasSize(20);
        assertRejected(search("{\"titles\":[" + twenty + ",\"u\"]}"), "invalid", 400);
        assertRejected(search("{\"titles\":\"UX\"}"), "invalid", 400);
        assertRejected(search("{\"titles\":[1]}"), "invalid", 400);
        assertRejected(search("{\"titles\":[null]}"), "invalid", 400);
        assertRejected(search("{\"titles\":[{\"a\":1}]}"), "invalid", 400);
        assertRejected(search("{\"titles\":[\"  \"]}"), "invalid", 400);
        assertRejected(search("{\"cities\":[\"" + "c".repeat(101) + "\"]}"), "invalid", 400);
        assertRejected(search("{\"regions\":[\"a\\u0000b\"]}"), "invalid", 400);
        assertRejected(search("{\"cities\":[\"line\\nbreak\"]}"), "invalid", 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"sales-ops\"", "\"\"", "\"DESIGN; DROP TABLE users\"", "7"})
    void aFamilyMustBeOneOfTheFour(String family) {
        assertRejected(search("{\"families\":[" + family + "]}"), "invalid", 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"U\"", "\"USA\"", "\"1A\"", "\"U S\"", "\"Ü\"", "\"..\""})
    void aCountryIsTwoLettersOnly(String country) {
        assertRejected(search("{\"countries\":[" + country + "]}"), "invalid", 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"anywhere\"", "\"remote ; x\"", "1", "[\"remote\"]", "\"\""})
    void aWorkModeIsRemoteHybridOrOnSite(String mode) {
        assertRejected(search("{\"titles\":[\"x\"],\"workMode\":" + mode + "}"), "invalid", 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"150000\"", "-1", "10000001", "true", "[1]", "{\"a\":1}", "1e400"})
    void aPayFloorIsANumberFromZeroToTenMillion(String pay) {
        assertRejected(search("{\"titles\":[\"x\"],\"minPay\":" + pay + "}"), "invalid", 400);
    }

    @Test
    void aBodyThatIsNotOneJsonObjectOrIsTooLargeOrTooDeepIsRefusedWithoutEchoingIt() {
        assertRejected("[]", "invalid", 400);
        assertRejected("{\"name\":\"a\"", "invalid", 400);
        assertRejected("{\"name\":\"a\",\"filters\":{\"titles\":[\"x\"]}} trailing", "invalid", 400);
        assertRejected("{\"name\":\"a\",\"filters\":" + "{\"a\":".repeat(20) + "1" + "}".repeat(20) + "}", "invalid", 400);
        assertThatThrownBy(() -> validator.readBody(new java.io.ByteArrayInputStream(new byte[64 * 1024 + 1])))
                .isInstanceOfSatisfying(StateValidator.Rejected.class, e -> assertThat(e.status()).isEqualTo(413));
    }

    @Test
    void aRefusalNeverCarriesTheContentItRefused() {
        assertThatThrownBy(() -> validator.newSearch(bytes(search("{\"titles\":[\"secret-title\"],\"workMode\":\"secret-mode\"}"))))
                .isInstanceOf(StateValidator.Rejected.class)
                .satisfies(e -> assertThat(e.getMessage() + e.getCause()).doesNotContain("secret"));
    }

    @Test
    void theAlertFrequencyIsOneOfTheFiveSettings() {
        for (String ok : new String[] {"AFTER_CRAWL", "DAILY", "WEEKLY", "OFF"}) {
            assertThat(validator.alertFrequency(bytes("{\"frequency\":\"" + ok + "\"}"))).isEqualTo(ok);
        }
        for (String bad : new String[] {"{\"frequency\":\"HOURLY\"}", "{\"frequency\":\"daily\"}", "{\"frequency\":1}", "{}",
                "{\"frequency\":\"DAILY\",\"x\":1}", "[]"}) {
            assertThatThrownBy(() -> validator.alertFrequency(bytes(bad))).as(bad).isInstanceOf(StateValidator.Rejected.class);
        }
    }

    @Test
    void aSearchIdIsAUuidOrNobodysSearch() {
        assertThat(SearchValidator.searchId("3f2504e0-4f89-41d3-9a0c-0305e82c3301")).isPresent();
        assertThat(SearchValidator.searchId("3f2504e04f8941d39a0c0305e82c3301")).isEmpty();
        assertThat(SearchValidator.searchId("not-a-uuid")).isEmpty();
        assertThat(SearchValidator.searchId("' OR 1=1 --")).isEmpty();
        assertThat(SearchValidator.searchId(null)).isEmpty();
    }
}
