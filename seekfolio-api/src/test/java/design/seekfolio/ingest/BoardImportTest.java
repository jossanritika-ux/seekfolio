package design.seekfolio.ingest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BoardImportTest {

    @Test
    void readsCompaniesWithOptionalHintsAndSkipsCommentsAndBlanks() {
        var parsed = BoardImport.parse(List.of("# seed", "", "Figma", "Etsy | workday:etsy.wd5/etsy/Etsy_Careers",
                "  Notion | greenhouse:notion | lever:notion  "));

        assertThat(parsed.seeds()).containsExactly(new BoardImport.Seed("Figma", List.of()),
                new BoardImport.Seed("Etsy", List.of("workday:etsy.wd5/etsy/Etsy_Careers")),
                new BoardImport.Seed("Notion", List.of("greenhouse:notion", "lever:notion")));
        assertThat(parsed.invalid()).isZero();
        assertThat(parsed.hosts()).contains("etsy.wd5.myworkdayjobs.com", "api.lever.co");
    }

    @Test
    void aLineWithAnyInvalidFieldIsDroppedWhole() {
        var parsed = BoardImport.parse(List.of("Good Co", "Bad | greenhouse:../x", "Worse | unknown:token",
                "Bare | token", "Ctrl\u0007Co", "<script>", "x".repeat(401), "Evil | workday:a/../b/c", "| lever:x"));

        assertThat(parsed.seeds()).extracting(BoardImport.Seed::company).containsExactly("Good Co");
        assertThat(parsed.invalid()).isEqualTo(8);
    }

    @Test
    void duplicatesAreCountedNotRepeated() {
        var parsed = BoardImport.parse(List.of("Figma", "figma", "FIGMA | lever:figma"));

        assertThat(parsed.seeds()).hasSize(1);
        assertThat(parsed.duplicates()).isEqualTo(2);
    }

    @Test
    void anOversizedOrNonUtf8FileIsRefusedWithoutEchoingItsContent(@TempDir Path dir) throws IOException {
        Path big = dir.resolve("big.txt");
        Files.write(big, new byte[(int) BoardImport.MAX_FILE_BYTES + 1]);
        Path bad = dir.resolve("bad.txt");
        Files.write(bad, new byte[] {'S', 'e', 'c', 'r', 'e', 't', (byte) 0xff, (byte) 0xfe});

        assertThatThrownBy(() -> BoardImport.read(big)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("seed file is too large");
        assertThatThrownBy(() -> BoardImport.read(bad)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("seed file is not UTF-8 text");
    }

    @Test
    void readsAFileAndReportsCountsOnly(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("seed.txt");
        Files.writeString(file, "Figma | greenhouse:figma\nMissing Inc | lever:missing\nTaken Co | lever:taken\nbad|x:y\n",
                StandardCharsets.UTF_8);
        List<String> urls = new ArrayList<>();
        PoliteHttpClient http = new PoliteHttpClient() {
            @Override
            public Reply get(String url, ResponseKind kind) {
                urls.add(url);
                if (url.endsWith("/boards/figma")) {
                    return new Reply("{\"name\":\"Figma\"}", 16);
                }
                throw new SourceUnavailableException("x", 404);
            }

            @Override
            public Reply post(String url, String body, ResponseKind kind) {
                throw new AssertionError("no post expected");
            }
        };
        Board taken = new Board("lever", "taken", "Taken Co");
        MemoryBoardRegistry registry = new MemoryBoardRegistry(List.of(taken));
        registry.row(taken).status = "DO_NOT_COLLECT";
        var prober = new BoardProber(http, registry, new MemoryProbeMisses(),
                Clock.fixed(Instant.parse("2026-12-21T10:00:00Z"), ZoneOffset.UTC));

        var report = new BoardImport(prober).run(BoardImport.read(file));

        assertThat(report).isEqualTo(new BoardImport.Report(4, 1, 0, 1, 1, 0, 0, 1, 0));
        assertThat(registry.find("greenhouse", "figma")).isPresent();
        assertThat(urls).hasSize(2);
        assertThat(report.toString()).doesNotContain("Figma", "Missing");
    }
}
