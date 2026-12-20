package design.seekfolio.ingest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The board list is configuration ({@code seekfolio.ingest.boards}). It must equal the
 * frontend's own {@code BOARDS} (minus Workday), which {@code tools/capture-goldens.mjs}
 * writes to {@code fixtures/boards.json}; the two cannot drift unnoticed.
 */
class BoardConfigurationTest {

    private static final Path BOARDS_JSON = Path.of("src/test/resources/fixtures/boards.json");

    @EnableConfigurationProperties(IngestProperties.class)
    static class Config {
    }

    private static List<Board> configured() {
        List<Board>[] out = new List[1];
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Config.class)
                .run(ctx -> out[0] = ctx.getBean(IngestProperties.class).boards());
        return out[0];
    }

    private static List<Board> expected() {
        try {
            JsonNode json = new ObjectMapper().readTree(Files.readString(BOARDS_JSON));
            return java.util.stream.StreamSupport.stream(json.spliterator(), false)
                    .map(b -> new Board(b.get("provider").asText(), b.get("token").asText(), b.get("company").asText()))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void theConfiguredBoardsEqualTheFrontendList() {
        assertThat(expected()).hasSize(22);
        assertThat(configured()).containsExactlyInAnyOrderElementsOf(expected());
    }

    @Test
    void noConfiguredBoardIsWorkday() {
        assertThat(configured()).extracting(Board::provider).doesNotContain("workday");
    }

    @Test
    void aBoardWithAnUnsafeTokenOrUnknownProviderIsRejected() {
        assertThatThrownBy(() -> new Board("greenhouse", "../x", "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("greenhouse", "", "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("greenhouse", "a".repeat(65), "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("evil", "x", "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("lever", null, "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board(null, "x", "X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Board("lever", "x", " ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noBoardsConfiguredIsAnEmptyList() {
        assertThat(new IngestProperties(null).boards()).isEmpty();
    }

    @Test
    void aBoardNamesItsSource() {
        assertThat(new Board("greenhouse", "figma", "Figma").source()).isEqualTo("greenhouse:figma");
    }
}
