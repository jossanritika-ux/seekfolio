package design.seekfolio.jobs;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The curated skills and tools of {@code keywords/skills.txt} (see the comment at its top for the format),
 * loaded once, and found in a line of text as whole words or phrases. Pure apart from the one resource read.
 *
 * <p>A name is a pattern: case-insensitive unless it starts with {@code !}; a space or hyphen matches any
 * run of spaces and hyphens; a {@code /} may have spaces around it; a final {@code s} or {@code es} is
 * allowed after a letter; and it may not start or end inside a longer word, where {@code + # .} count as
 * letters (so "C" is not in "C++", "JS" is not in "Node.js", "R" is not in "React"). A name starting with
 * {@code ?} is short and ambiguous: it counts only in a list on a line that names another language, or
 * as "in Go," before punctuation. When two hits overlap the longer wins ("React Native" over "React").
 */
final class SkillVocabulary {

    static final String RESOURCE = "/keywords/skills.txt";
    static final String LANGUAGES = "Languages";

    /** One way a skill is written: its text as in the file, the document-frequency term and the pattern. */
    record Variant(String text, String term, Pattern pattern, boolean ambiguous, String probe) {
    }

    /** One skill: the name shown, the other names it goes by, its category and every way it is written. */
    record Skill(String name, List<String> aliases, String category, List<Variant> variants) {
    }

    /** A skill found at {@code [start, end)} of a line, written as {@code variant}. */
    record Hit(Skill skill, Variant variant, int start, int end) {
    }

    private static final Pattern LIST_BEFORE = Pattern.compile("(?:[,/(]\\s*|\\b(?:and|or)\\s+)$");
    private static final Pattern LIST_AFTER = Pattern.compile("^(?:\\s*[,/)]|\\s+(?:and|or)\\b)");
    private static final Pattern IN_BEFORE = Pattern.compile("\\bin\\s+$");
    private static final Pattern PUNCT_AFTER = Pattern.compile("^(?:\\s*[,.;)]|\\s*$)");

    private static final SkillVocabulary DEFAULT = load();

    private final List<Skill> skills;

    private SkillVocabulary(List<Skill> skills) {
        this.skills = List.copyOf(skills);
    }

    /** The vocabulary of the bundled {@code keywords/skills.txt}, read once. */
    static SkillVocabulary standard() {
        return DEFAULT;
    }

    private static SkillVocabulary load() {
        try (InputStream in = SkillVocabulary.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing resource " + RESOURCE);
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A vocabulary in the format of {@code skills.txt}. A name given twice is an error. */
    static SkillVocabulary parse(String text) {
        List<Skill> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String category = "";
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.startsWith("# ==")) {
                category = line.replaceAll("^# ==\\s*|\\s*==$", "");
                continue;
            }
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            List<Variant> variants = new ArrayList<>();
            List<String> names = new ArrayList<>();
            for (String part : line.split("\\|")) {
                String name = part.strip();
                if (name.isEmpty()) {
                    continue;
                }
                Variant v = variant(name);
                if (!seen.add(v.text().toLowerCase(Locale.ROOT))) {
                    throw new IllegalStateException("skill name given twice: " + v.text());
                }
                variants.add(v);
                names.add(v.text());
            }
            if (!variants.isEmpty()) {
                out.add(new Skill(names.get(0), List.copyOf(names.subList(1, names.size())), category, List.copyOf(variants)));
            }
        }
        return new SkillVocabulary(out);
    }

    private static Variant variant(String name) {
        boolean ambiguous = name.startsWith("?");
        boolean exactCase = ambiguous || name.startsWith("!");
        String text = exactCase ? name.substring(1).strip() : name;
        StringBuilder re = new StringBuilder("(?<![A-Za-z0-9+#.])");
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == ' ' || ch == '-') {
                while (i + 1 < text.length() && (text.charAt(i + 1) == ' ' || text.charAt(i + 1) == '-')) {
                    i++;
                }
                re.append("[\\s\\-]+");
            } else if (ch == '/') {
                re.append("\\s*/\\s*");
            } else if (Character.isLetterOrDigit(ch)) {
                re.append(ch);
            } else {
                re.append('\\').append(ch);
            }
        }
        if (!exactCase && Character.isLetter(text.charAt(text.length() - 1))) {
            re.append("(?:e?s)?");
        }
        re.append("(?![A-Za-z0-9+#&]|\\.[A-Za-z0-9])");
        Pattern pattern = Pattern.compile(re.toString(), exactCase ? 0 : Pattern.CASE_INSENSITIVE);
        String lower = text.toLowerCase(Locale.ROOT);
        String probe = lower.split("[\\s\\-/]+")[0];
        return new Variant(text, term(lower), pattern, ambiguous, probe);
    }

    /**
     * The text a skill's document frequency is counted on: what {@code JdbcPostingKeywordStore} compares
     * with (lower case, hyphen and slash as a space), each word's plural off so the singular counts too.
     */
    private static String term(String lower) {
        List<String> out = new ArrayList<>();
        for (String w : lower.replace('-', ' ').replace('/', ' ').strip().split("\\s+")) {
            out.add(PostingKeywords.stem(w));
        }
        return String.join(" ", out);
    }

    List<Skill> skills() {
        return skills;
    }

    /** The skills that may be in {@code text}: a cheap substring test, so {@link #find} tries only those. */
    List<Skill> present(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return skills.stream().filter(s -> s.variants().stream().anyMatch(v -> lower.contains(v.probe()))).toList();
    }

    /** The skills of {@code among} named in one line, left to right, no two overlapping. */
    List<Hit> find(String line, List<Skill> among) {
        List<Hit> all = new ArrayList<>();
        List<Hit> ambiguous = new ArrayList<>();
        for (Skill s : among) {
            for (Variant v : s.variants()) {
                Matcher m = v.pattern().matcher(line);
                while (m.find()) {
                    (v.ambiguous() ? ambiguous : all).add(new Hit(s, v, m.start(), m.end()));
                }
            }
        }
        boolean languageList = all.stream().anyMatch(h -> h.skill().category().equals(LANGUAGES));
        for (Hit h : ambiguous) {
            String before = line.substring(0, h.start());
            String after = line.substring(h.end());
            boolean inList = languageList && (LIST_BEFORE.matcher(before).find() || LIST_AFTER.matcher(after).find());
            if (inList || (IN_BEFORE.matcher(before).find() && PUNCT_AFTER.matcher(after).find())) {
                all.add(h);
            }
        }
        all.sort(Comparator.comparingInt((Hit h) -> h.start() - h.end()).thenComparingInt(Hit::start));
        List<Hit> kept = new ArrayList<>();
        for (Hit h : all) {
            if (kept.stream().noneMatch(k -> h.start() < k.end() && k.start() < h.end())) {
                kept.add(h);
            }
        }
        kept.sort(Comparator.comparingInt(Hit::start));
        return kept;
    }
}
