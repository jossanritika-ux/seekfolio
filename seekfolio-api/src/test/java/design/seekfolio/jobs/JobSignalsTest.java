package design.seekfolio.jobs;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The server-side signals must say what {@code live.js} used to find in the text. The expected
 * values in {@code job-signals-parity.json} were produced once by running the real JavaScript
 * patterns (SKILL_PATTERNS and fitFor) in node over each text; this test needs no node.
 */
class JobSignalsTest {

    @Test
    void everyTextGivesWhatTheJavaScriptPatternsGave() throws Exception {
        JsonNode table;
        try (InputStream in = getClass().getResourceAsStream("/job-signals-parity.json")) {
            table = new ObjectMapper().readTree(in);
        }
        assertThat(table.size()).isGreaterThanOrEqualTo(25);

        for (JsonNode row : table) {
            String text = row.get("text").asText();
            List<String> skills = new ArrayList<>();
            row.get("skills").forEach(n -> skills.add(n.asText()));
            JobSignals expected = new JobSignals(
                    row.get("yearsRequired").isNull() ? null : row.get("yearsRequired").asInt(),
                    skills,
                    row.get("sponsorship").isNull() ? null : row.get("sponsorship").asText());

            assertThat(JobSignals.of(text)).as(text).isEqualTo(expected);
        }
    }

    @Test
    void theTableCoversEverySkillAndBothSponsorshipAnswers() throws Exception {
        JsonNode table;
        try (InputStream in = getClass().getResourceAsStream("/job-signals-parity.json")) {
            table = new ObjectMapper().readTree(in);
        }
        java.util.Set<String> skills = new java.util.TreeSet<>();
        java.util.Set<String> answers = new java.util.HashSet<>();
        for (JsonNode row : table) {
            row.get("skills").forEach(n -> skills.add(n.asText()));
            answers.add(row.get("sponsorship").asText());
        }

        assertThat(skills).hasSize(13);
        assertThat(answers).containsExactlyInAnyOrder("no", "yes", "null");
    }

    @Test
    void aNoBreaksTheTieAndAnUnreadableTextSaysNothing() {
        assertThat(JobSignals.of("We do not sponsor, but sponsorship is available.").sponsorship()).isEqualTo("no");
        assertThat(JobSignals.of(null)).isEqualTo(new JobSignals(null, List.of(), null));
    }
}
