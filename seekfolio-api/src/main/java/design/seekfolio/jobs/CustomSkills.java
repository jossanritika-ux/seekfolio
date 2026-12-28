package design.seekfolio.jobs;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A must-have skill the user typed, one that is not in {@link JobSignals}' table. It fits a posting whose title or
 * text names it as a whole word or phrase: case-insensitive, not inside a longer word ("R" is not in "React"), every
 * other character literal ("C++", "Node.js"). The site's {@code skill-patterns.js customSkillRe} is the same rule.
 *
 * <p>The list the API holds in memory has no posting text, so the matching postings are asked of the store, one
 * query per skill, through an {@link Index}; see {@link JdbcCustomSkillIndex}.
 */
public final class CustomSkills {

    /** At most this many must-have skills in one search, each at most {@link #MAX_LENGTH} characters. */
    public static final int MAX_SKILLS = 5;
    public static final int MAX_LENGTH = 60;

    /** The ids of the open postings that name one custom skill, or {@code null} when that cannot be known now. */
    public interface Index {
        Set<String> idsMentioning(String skill);
    }

    /** No store: a custom skill is "not stated" for every posting. */
    public static final Index NONE = skill -> null;

    /** Not a letter, digit or underscore on either side; the same in Java and JavaScript ({@code \p{L}\p{N}_}). */
    private static final String EDGE = "[\\p{L}\\p{N}_]";

    private CustomSkills() {
    }

    /** A 400 for a search with more than five must-have skills or one longer than 60 characters. */
    static void check(List<String> skills) {
        if (skills == null) {
            return;
        }
        if (skills.size() > MAX_SKILLS || skills.stream().anyMatch(s -> s != null && s.length() > MAX_LENGTH)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "too_many_skills");
        }
    }

    private static String[] words(String skill) {
        return skill.strip().split("\\s+");
    }

    /** The Java form of the rule, for a text held in memory (tests, and a posting read one at a time). */
    static Pattern pattern(String skill) {
        String body = Arrays.stream(words(skill)).map(Pattern::quote).collect(Collectors.joining("\\s+"));
        return Pattern.compile("(?<!" + EDGE + ")" + body + "(?!" + EDGE + ")",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    }

    /**
     * The PostgreSQL ({@code ~*}) form. PostgreSQL has no look-behind with {@code \p{L}}, so an edge is the start, the
     * end or a character that is not {@code [[:alnum:]_]}. Every character that is not a letter, digit or space is
     * escaped with a backslash, which makes it literal in an advanced regular expression.
     */
    static String postgresRegex(String skill) {
        String body = Arrays.stream(words(skill)).map(CustomSkills::escapePostgres).collect(Collectors.joining("\\s+"));
        return "(^|[^[:alnum:]_])" + body + "($|[^[:alnum:]_])";
    }

    private static String escapePostgres(String word) {
        StringBuilder out = new StringBuilder();
        word.codePoints().forEach(c -> {
            if (!Character.isLetterOrDigit(c)) {
                out.append('\\');
            }
            out.appendCodePoint(c);
        });
        return out.toString();
    }

    /**
     * A cheap {@code ILIKE} prefilter: the longest word of the skill, with {@code \}, {@code %} and {@code _} escaped
     * so that they are literal ({@code ESCAPE '\'}). Every posting the regular expression matches contains it.
     */
    static String likePattern(String skill) {
        String longest = Arrays.stream(words(skill)).max(Comparator.comparingInt(String::length)).orElse("");
        return "%" + longest.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}
