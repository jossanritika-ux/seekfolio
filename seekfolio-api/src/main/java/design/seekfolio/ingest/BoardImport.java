package design.seekfolio.ingest;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads a seed file and probes each company in it. One company per line, optionally followed by hints
 * separated by {@code |}: {@code Figma | greenhouse:figma | lever:figma}, or {@code Etsy | workday:etsy.wd5/etsy/Etsy_Careers}.
 * Blank lines and lines starting with {@code #} are ignored. Every field is validated; a line with any
 * invalid field is dropped whole, and only counts are ever reported: never a company name or a token.
 */
public class BoardImport {

    static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    static final int MAX_LINES = 50_000;
    static final int MAX_LINE_CHARS = 400;

    /** Letters, digits, spaces and the punctuation company names use; no control characters. */
    private static final Pattern COMPANY = Pattern.compile("^[\\p{L}\\p{N}][\\p{L}\\p{N} .,&'()+/!-]{0,99}$");

    /** One validated line. */
    public record Seed(String company, List<String> hints) {
    }

    /** The valid lines of a file, and how many lines were dropped. */
    public record Parsed(List<Seed> seeds, int lines, int invalid, int duplicates) {

        /** The hosts probing these seeds may contact. */
        public Set<String> hosts() {
            List<BoardProber.Hint> hints = new ArrayList<>();
            seeds.forEach(s -> s.hints().forEach(h -> BoardProber.Hint.parse(h).ifPresent(hints::add)));
            return BoardProber.hostsFor(hints);
        }
    }

    /** What an import did, in counts. */
    public record Report(int lines, int invalid, int duplicates, int hits, int misses, int unknown,
            int skippedRecentMiss, int skippedTakedown, int known) {
    }

    private final BoardProber prober;

    public BoardImport(BoardProber prober) {
        this.prober = prober;
    }

    /** Reads and validates the file. Fails, saying nothing of its content, when it is too large or not UTF-8. */
    public static Parsed read(Path file) throws IOException {
        if (Files.size(file) > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("seed file is too large");
        }
        List<String> lines = new ArrayList<>();
        var decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try (BufferedReader reader = new BufferedReader(new java.io.InputStreamReader(Files.newInputStream(file), decoder))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (lines.size() >= MAX_LINES) {
                    throw new IllegalArgumentException("seed file has too many lines");
                }
                lines.add(line);
            }
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("seed file is not UTF-8 text");
        }
        return parse(lines);
    }

    /** Validates the lines. */
    public static Parsed parse(List<String> lines) {
        List<Seed> seeds = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int invalid = 0;
        int duplicates = 0;
        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            Seed seed = line.length() > MAX_LINE_CHARS ? null : seed(line);
            if (seed == null) {
                invalid++;
            } else if (!seen.add(seed.company().toLowerCase(Locale.ROOT))) {
                duplicates++;
            } else {
                seeds.add(seed);
            }
        }
        return new Parsed(List.copyOf(seeds), lines.size(), invalid, duplicates);
    }

    private static Seed seed(String line) {
        String[] fields = line.split("\\|", -1);
        String company = fields[0].strip();
        if (!COMPANY.matcher(company).matches()) {
            return null;
        }
        List<String> hints = new ArrayList<>();
        for (int i = 1; i < fields.length; i++) {
            String hint = fields[i].strip();
            if (BoardProber.Hint.parse(hint).isEmpty() || hint.indexOf(':') < 0) {
                return null;
            }
            hints.add(hint);
        }
        return new Seed(company, List.copyOf(hints));
    }

    /** Probes every seed, one company at a time. */
    public Report run(Parsed parsed) {
        int hits = 0;
        int misses = 0;
        int unknown = 0;
        int recent = 0;
        int takedown = 0;
        int known = 0;
        for (Seed seed : parsed.seeds()) {
            switch (prober.probeDetailed(seed.company(), seed.hints()).outcome()) {
                case HIT -> hits++;
                case MISS -> misses++;
                case UNKNOWN -> unknown++;
                case SKIPPED_RECENT_MISS -> recent++;
                case SKIPPED_TAKEDOWN -> takedown++;
                case KNOWN -> known++;
            }
        }
        return new Report(parsed.lines(), parsed.invalid(), parsed.duplicates(), hits, misses, unknown, recent,
                takedown, known);
    }
}
