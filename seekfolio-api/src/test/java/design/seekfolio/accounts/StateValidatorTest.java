package design.seekfolio.accounts;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The limits on what a user may store, one by one, including a hostile deeply nested body. */
class StateValidatorTest {

    private final StateValidator validator = new StateValidator();

    private static byte[] bytes(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static void assertRejected(Runnable call, String code, int status) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(StateValidator.Rejected.class, e -> {
            assertThat(e.code()).isEqualTo(code);
            assertThat(e.status()).isEqualTo(status);
        });
    }

    private static String nested(int levels) {
        return "{\"a\":".repeat(levels) + "1" + "}".repeat(levels);
    }

    @Test
    void aProfileWithEveryKnownFieldIsAccepted() {
        ObjectNode profile = validator.profile(bytes("""
                {"name":"Ann","title":"Product Designer","skills":["Figma","Research"],"years":7,
                 "email":"ann@example.com","site":"https://ann.example","location":"Berlin"}"""));

        assertThat(profile.get("skills")).hasSize(2);
    }

    @Test
    void anUnknownTopLevelProfileKeyIsRefused() {
        assertRejected(() -> validator.profile(bytes("{\"name\":\"Ann\",\"isAdmin\":true}")), "invalid", 400);
        assertRejected(() -> validator.profile(bytes("{\"__proto__\":{}}")), "invalid", 400);
    }

    @Test
    void aProfileFieldOfTheWrongKindIsRefused() {
        assertRejected(() -> validator.profile(bytes("{\"name\":{\"first\":\"Ann\"}}")), "invalid", 400);
        assertRejected(() -> validator.profile(bytes("{\"skills\":\"Figma\"}")), "invalid", 400);
        assertRejected(() -> validator.profile(bytes("{\"skills\":[1,2]}")), "invalid", 400);
        assertRejected(() -> validator.profile(bytes("{\"years\":[1]}")), "invalid", 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "\"text\"", "42", "null", "", "{", "{\"name\":\"Ann\"} {\"name\":\"Bob\"}", "{\"name\":\"Ann\"}x"})
    void aBodyThatIsNotOneJsonObjectIsRefused(String body) {
        assertRejected(() -> validator.profile(bytes(body)), "invalid", 400);
    }

    @Test
    void aBodyOver64KilobytesIsRefusedWhileItIsRead() {
        byte[] huge = new byte[StateValidator.MAX_BODY_BYTES + 1];
        java.util.Arrays.fill(huge, (byte) ' ');
        CountingStream stream = new CountingStream(huge.length * 100);

        assertRejected(() -> {
            try {
                validator.readBody(stream);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }, "too_large", 413);
        assertThat(stream.read).as("reading stops just past the limit").isLessThanOrEqualTo(StateValidator.MAX_BODY_BYTES + 1);
        assertRejected(() -> validator.profile(huge), "too_large", 413);
    }

    @Test
    void aBodyOfExactly64KilobytesIsRead() throws Exception {
        byte[] exact = new byte[StateValidator.MAX_BODY_BYTES];

        assertThat(validator.readBody(new ByteArrayInputStream(exact))).hasSize(StateValidator.MAX_BODY_BYTES);
    }

    @Test
    void nestingDeeperThanEightLevelsIsRefused() {
        assertThatCode(() -> validator.fitRules(bytes(nested(8)))).doesNotThrowAnyException();
        assertRejected(() -> validator.fitRules(bytes(nested(9))), "invalid", 400);
    }

    @Test
    void arraysCountAsLevelsToo() {
        String ok = "{\"a\":" + "[".repeat(7) + "1" + "]".repeat(7) + "}";
        String tooDeep = "{\"a\":" + "[".repeat(8) + "1" + "]".repeat(8) + "}";

        assertThatCode(() -> validator.fitRules(bytes(ok))).doesNotThrowAnyException();
        assertRejected(() -> validator.fitRules(bytes(tooDeep)), "invalid", 400);
    }

    @Test
    void aHostileBodyNestedTensOfThousandsOfLevelsIsRefusedWithoutOverflowingTheStack() {
        String arrays = "[".repeat(60_000);
        String objects = "{\"a\":".repeat(12_000);

        assertRejected(() -> validator.fitRules(bytes("{\"a\":" + arrays)), "invalid", 400);
        assertRejected(() -> validator.fitRules(bytes(objects)), "invalid", 400);
        assertRejected(() -> validator.fitRules(bytes(nested(10_000))), "invalid", 400);
    }

    @Test
    void aResumeOfTextLinesAndAFileNameIsAccepted() {
        ObjectNode resume = validator.resume(bytes("{\"lines\":[\"Ann Lee\",\"Designer\"],\"fileName\":\"ann.pdf\"}"));
        assertThat(resume.get("lines")).hasSize(2);
        assertThat(resume.get("fileName").textValue()).isEqualTo("ann.pdf");

        String lines = "\"x\",".repeat(StateValidator.MAX_RESUME_LINES - 1) + "\"x\"";
        assertThatCode(() -> validator.resume(bytes("{\"lines\":[" + lines + "],\"fileName\":\"" + "f".repeat(100) + "\"}")))
                .doesNotThrowAnyException();
        String longest = "x".repeat(StateValidator.MAX_STRING_LENGTH);
        assertThatCode(() -> validator.resume(bytes("{\"lines\":[\"" + longest + "\"],\"fileName\":\"a\"}"))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"lines\":[],\"fileName\":\"a.pdf\"}",
            "{\"fileName\":\"a.pdf\"}",
            "{\"lines\":[\"a\"]}",
            "{\"lines\":[\"a\"],\"fileName\":\"a.pdf\",\"extra\":1}",
            "{\"lines\":[\"a\"],\"fileName\":1}",
            "{\"lines\":\"a\",\"fileName\":\"a.pdf\"}",
            "{\"lines\":[\"a\",2],\"fileName\":\"a.pdf\"}",
            "{\"lines\":[\"a\\u0000b\"],\"fileName\":\"a.pdf\"}",
            "{\"lines\":[\"a\"],\"fileName\":\"a\\u0000.pdf\"}",
            "{\"lines\":[[\"a\"]],\"fileName\":\"a.pdf\"}"})
    void aMalformedResumeIsRefused(String body) {
        assertRejected(() -> validator.resume(bytes(body)), "invalid", 400);
    }

    @Test
    void aResumeOverTheLimitsIsRefused() {
        String tooMany = "\"x\",".repeat(StateValidator.MAX_RESUME_LINES) + "\"x\"";
        assertRejected(() -> validator.resume(bytes("{\"lines\":[" + tooMany + "],\"fileName\":\"a.pdf\"}")), "invalid", 400);
        String longLine = "x".repeat(StateValidator.MAX_STRING_LENGTH + 1);
        assertRejected(() -> validator.resume(bytes("{\"lines\":[\"" + longLine + "\"],\"fileName\":\"a.pdf\"}")), "invalid", 400);
        assertRejected(() -> validator.resume(bytes("{\"lines\":[\"a\"],\"fileName\":\"" + "f".repeat(101) + "\"}")), "invalid", 400);
        byte[] huge = new byte[StateValidator.MAX_BODY_BYTES + 1];
        assertRejected(() -> validator.resume(huge), "too_large", 413);
    }

    @Test
    void aConsentNamesAKnownPurposeAndAShortPolicyVersion() {
        assertThat(validator.consentPurpose("terms")).isEqualTo("terms");
        assertThat(validator.consentPurpose("resume_storage")).isEqualTo("resume_storage");
        for (String bad : new String[] {"", "Terms", "marketing", "terms ", "../terms", "resume-storage"}) {
            assertRejected(() -> validator.consentPurpose(bad), "invalid", 400);
        }
        assertRejected(() -> validator.consentPurpose(null), "invalid", 400);

        assertThat(validator.policyVersion(bytes("{\"policyVersion\":\"2026-12-27\"}"))).isEqualTo("2026-12-27");
        assertThat(validator.policyVersion(bytes("{\"policyVersion\":\"" + "v".repeat(32) + "\"}"))).hasSize(32);
        for (String bad : new String[] {"{}", "[]", "{\"policyVersion\":null}", "{\"policyVersion\":20261227}",
                "{\"policyVersion\":\"\"}", "{\"policyVersion\":\"" + "v".repeat(33) + "\"}",
                "{\"policyVersion\":\"a b\"}", "{\"policyVersion\":\"a/b\"}", "{\"policyVersion\":\"a\\u0000\"}",
                "{\"policyVersion\":\"2026-12-27\",\"purpose\":\"terms\"}"}) {
            assertRejected(() -> validator.policyVersion(bytes(bad)), "invalid", 400);
        }
    }

    @Test
    void aStringOver2000CharactersIsRefusedWhereverItSits() {
        String ok = "x".repeat(2_000);
        String long_ = "x".repeat(2_001);

        assertThatCode(() -> validator.profile(bytes("{\"name\":\"" + ok + "\"}"))).doesNotThrowAnyException();
        assertRejected(() -> validator.profile(bytes("{\"name\":\"" + long_ + "\"}")), "invalid", 400);
        assertRejected(() -> validator.profile(bytes("{\"skills\":[\"" + long_ + "\"]}")), "invalid", 400);
        assertRejected(() -> validator.fitRules(bytes("{\"titles\":{\"deep\":[\"" + long_ + "\"]}}")), "invalid", 400);
    }

    @Test
    void aFieldNameOver100CharactersOrANulCharacterIsRefused() {
        assertRejected(() -> validator.fitRules(bytes("{\"" + "k".repeat(101) + "\":1}")), "invalid", 400);
        assertRejected(() -> validator.profile(bytes("{\"name\":\"An\\u0000n\"}")), "invalid", 400);
        assertRejected(() -> validator.fitRules(bytes("{\"a\\u0000b\":1}")), "invalid", 400);
    }

    @Test
    void theConfirmedFlagIsTakenOutOfTheRulesAndMustBeABoolean() {
        StateValidator.FitRulesInput input = validator.fitRules(bytes("{\"confirmed\":true,\"a\":1}"));
        assertThat(input.confirmed()).isTrue();
        assertThat(input.data().has("confirmed")).isFalse();
        assertThat(validator.fitRules(bytes("{\"a\":1}")).confirmed()).isNull();
        assertRejected(() -> validator.fitRules(bytes("{\"confirmed\":\"yes\"}")), "invalid", 400);
    }

    @Test
    void fitRulesTakeTheirVersionFromTheBodyAndDefaultToOne() {
        assertThat(validator.fitRules(bytes("{\"salaryFloor\":90000}")).version()).isEqualTo(1);
        assertThat(validator.fitRules(bytes("{\"salaryFloor\":90000}")).data().get("version").intValue()).isEqualTo(1);
        assertThat(validator.fitRules(bytes("{\"version\":3}")).version()).isEqualTo(3);
        for (String bad : new String[] {"0", "-1", "\"2\"", "1.5", "1000001", "null", "true"}) {
            assertRejected(() -> validator.fitRules(bytes("{\"version\":" + bad + "}")), "invalid", 400);
        }
    }

    @Test
    void anApplicationNeedsAJobIdAndAStatusAndNothingElse() {
        StateValidator.ApplicationInput input = validator.newApplication(
                bytes("{\"jobId\":\"gh-figma-1\",\"status\":\"Interview\",\"timeline\":[{\"at\":\"2026-12-01\",\"note\":\"call\"}]}"));
        assertThat(input.jobId()).isEqualTo("gh-figma-1");
        assertThat(input.status()).isEqualTo("Interview");
        assertThat(input.timeline()).hasSize(1);
        assertThat(validator.newApplication(bytes("{\"jobId\":\"a\",\"status\":\"Applied\"}")).timeline()).isNull();

        assertRejected(() -> validator.newApplication(bytes("{\"status\":\"Applied\"}")), "invalid", 400);
        assertRejected(() -> validator.newApplication(bytes("{\"jobId\":\"a b\",\"status\":\"Applied\"}")), "invalid", 400);
        assertRejected(() -> validator.newApplication(bytes("{\"jobId\":\"a'; DROP TABLE x;--\",\"status\":\"Applied\"}")), "invalid", 400);
        assertRejected(() -> validator.newApplication(bytes("{\"jobId\":\"a\"}")), "invalid", 400);
        assertRejected(() -> validator.newApplication(bytes("{\"jobId\":\"a\",\"status\":\"Applied\",\"userId\":\"x\"}")), "invalid", 400);
        assertRejected(() -> validator.newApplication(bytes("{\"jobId\":\"a\",\"status\":\"Applied\",\"timeline\":{}}")), "invalid", 400);
    }

    @Test
    void anApplicationStatusIsShortPlainText() {
        for (String bad : new String[] {"", "1", "<script>", "x".repeat(41), "a;b", "Applied\\nX"}) {
            assertRejected(() -> validator.changedApplication(bytes("{\"status\":\"" + bad + "\"}")), "invalid", 400);
        }
        assertThatCode(() -> validator.changedApplication(bytes("{\"status\":\"Offer received\"}"))).doesNotThrowAnyException();
    }

    @Test
    void aChangedApplicationCannotMoveToAnotherJobOrUser() {
        assertRejected(() -> validator.changedApplication(bytes("{\"status\":\"Applied\",\"jobId\":\"other\"}")), "invalid", 400);
        assertRejected(() -> validator.changedApplication(bytes("{\"status\":\"Applied\",\"id\":\"x\"}")), "invalid", 400);
    }

    @Test
    void aTimelineOfMoreThanTwoHundredEntriesIsRefused() {
        String entries = String.join(",", java.util.Collections.nCopies(201, "{}"));

        assertRejected(() -> validator.changedApplication(bytes("{\"status\":\"Applied\",\"timeline\":[" + entries + "]}")), "invalid", 400);
    }

    @Test
    void theSavedJobAndApplicationMaximumsAre500Each() {
        assertThatCode(() -> validator.checkRoomForSavedJob(499)).doesNotThrowAnyException();
        assertRejected(() -> validator.checkRoomForSavedJob(500), "limit_reached", 409);
        assertThatCode(() -> validator.checkRoomForApplication(499)).doesNotThrowAnyException();
        assertRejected(() -> validator.checkRoomForApplication(500), "limit_reached", 409);
    }

    @Test
    void aJobIdIsTheJobsApiIdOrNothing() {
        assertThat(validator.jobId("gh-figma_1")).isEqualTo("gh-figma_1");
        for (String bad : new String[] {"", "a b", "a/b", "a'b", "..", "a".repeat(101), null}) {
            assertRejected(() -> validator.jobId(bad), "invalid", 400);
        }
    }

    /** An endless stream of spaces that remembers how much was read from it. */
    private static final class CountingStream extends java.io.InputStream {

        private final long limit;
        long read;

        CountingStream(long limit) {
            this.limit = limit;
        }

        @Override
        public int read() {
            if (read >= limit) {
                return -1;
            }
            read++;
            return ' ';
        }
    }
}
