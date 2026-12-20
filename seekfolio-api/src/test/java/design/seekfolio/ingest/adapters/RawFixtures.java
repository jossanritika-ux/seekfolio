package design.seekfolio.ingest.adapters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.BoardResult;
import design.seekfolio.ingest.KnownPostings;
import design.seekfolio.ingest.SourceAdapter;

/** The recorded raw payloads, read through the real adapters with the clock frozen where the goldens froze it. */
public final class RawFixtures {

    public static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");
    public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    public static final KnownPostings NOTHING_KNOWN = id -> Optional.empty();

    private static final Path RAW = Path.of("src/test/resources/fixtures/raw");
    /** BOARDS in live.js names these; any other token (the edge cases) is its own company name. */
    private static final Map<String, String> COMPANY = Map.of("figma", "Figma", "linear", "Linear");

    private RawFixtures() {
    }

    /** {@code name} is the fixture name without extension, e.g. {@code greenhouse-figma}. */
    public static Board board(String name) {
        int dash = name.indexOf('-');
        String token = name.substring(dash + 1);
        return new Board(name.substring(0, dash), token, COMPANY.getOrDefault(token, token));
    }

    public static SourceAdapter adapter(String provider, StubHttp http) {
        return switch (provider) {
            case "greenhouse" -> new GreenhouseAdapter(http, CLOCK);
            case "ashby" -> new AshbyAdapter(http, CLOCK);
            case "lever" -> new LeverAdapter(http, CLOCK);
            case "workday" -> new WorkdayAdapter(http);
            default -> throw new IllegalArgumentException(provider);
        };
    }

    public static BoardResult fetch(String name) {
        Board board = board(name);
        return adapter(board.provider(), StubHttp.fixtures()).fetch(board, NOTHING_KNOWN);
    }

    public static Stream<String> boards() {
        try (Stream<Path> files = Files.list(RAW)) {
            List<String> names = files.map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith(".json"))
                    .map(n -> n.replaceFirst("-list\\.json$", "").replaceFirst("\\.json$", ""))
                    .filter(n -> !n.matches("greenhouse-.+-job-\\d+"))
                    .filter(n -> !n.startsWith("workday-")) // live.js has no Workday source to produce goldens
                    .sorted().toList();
            return names.stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
