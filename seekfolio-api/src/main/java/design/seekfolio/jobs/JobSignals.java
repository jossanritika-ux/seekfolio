package design.seekfolio.jobs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

/**
 * What {@code live.js} used to read out of a posting's full text: the years of experience it asks
 * for, the skill names it mentions and whether it offers sponsorship. They are worked out on the
 * server, from the stored text, so that {@code GET /api/jobs} does not have to carry the text.
 *
 * <p>Every pattern is a verbatim port of the JavaScript one ({@code SKILL_PATTERNS} and
 * {@code fitFor} in {@code live.js}), case-insensitive, and the skill list keeps its order. The
 * one dialect difference that matters is {@code \s}: in JavaScript it includes U+00A0 and the
 * other Unicode spaces, in Java it is ASCII only, so it is spelled out as {@link #S}.
 * {@code JobSignalsTest} replays a table of texts whose expected results came from the real
 * JavaScript patterns.
 *
 * @param yearsRequired the first number in "N+ years ... experience|design", or {@code null}
 * @param skills        the names of the skills the text mentions, in {@code SKILL_PATTERNS} order
 * @param sponsorship   {@code "no"}, {@code "yes"} or {@code null} when the text does not say
 */
@JsonInclude(Include.ALWAYS)
public record JobSignals(Integer yearsRequired, List<String> skills, String sponsorship) {

    /** Raise this when the patterns below change, so that the saved notes are written again. */
    static final int RULES = 1;

    /** JS {@code \s}: WhiteSpace and LineTerminator. */
    private static final String S =
            "[\\t\\n\\x{000B}\\f\\r \\x{00A0}\\x{1680}\\x{2000}-\\x{200A}\\x{2028}\\x{2029}\\x{202F}\\x{205F}\\x{3000}\\x{FEFF}]";

    private static Pattern js(String regex) {
        return Pattern.compile(regex.replace("\\s", S), Pattern.CASE_INSENSITIVE);
    }

    /** {@code words}: lower-case literals, one of which any match of {@code pattern} contains. */
    private record Skill(String name, Pattern pattern, String... words) {
    }

    private static final List<Skill> SKILLS = List.of(
            new Skill("Figma", js("\\bfigma\\b"), "figma"),
            new Skill("Interaction design", js("interaction design"), "interaction design"),
            new Skill("Prototyping", js("prototyp"), "prototyp"),
            new Skill("Design systems", js("design systems?\\b"), "design system"),
            new Skill("Accessibility (WCAG)", js("accessibility|\\bwcag\\b"), "accessibility", "wcag"),
            new Skill("Usability testing", js("usability (test|stud|research)"), "usability "),
            new Skill("User research", js("(user|customer) research"), "research"),
            new Skill("Wireframing", js("wirefram"), "wirefram"),
            new Skill("Visual design", js("visual design"), "visual design"),
            new Skill("Cross-functional collaboration", js("cross[- ]functional"), "functional"),
            new Skill("A/B testing", js("a/b test|experimentation"), "a/b test", "experimentation"),
            new Skill("SQL", js("\\bsql\\b"), "sql"),
            new Skill("B2B SaaS", js("\\bb2b\\b|\\bsaas\\b"), "b2b", "saas"));

    /** The table's own name of a skill, matched case-insensitively, or {@code null} for a skill it does not hold. */
    public static String builtInSkill(String name) {
        String wanted = name == null ? "" : name.strip();
        return SKILLS.stream().map(Skill::name).filter(n -> n.equalsIgnoreCase(wanted)).findFirst().orElse(null);
    }

    private static final Pattern YEARS = js(
            "(\\d{1,2})\\s*(?:\\+|(?:-|–|to)\\s*\\d{1,2}\\+?)?\\s*years?(?:['’])?\\s*(?:of)?\\s*[^.\\n]{0,40}?(?:experience|design)");

    private static final Pattern NO_SPONSORSHIP = js(
            "(unable|not able|not eligible|do(es)? not|don['’]t|cannot|can['’]t|will not|won['’]t|no)\\b[^.\\n]{0,60}sponsor|without[^.\\n]{0,40}sponsorship");

    private static final Pattern YES_SPONSORSHIP = js(
            "sponsorship (is )?(available|offered)|we (do |will |can )?sponsor\\b|visa sponsorship:?\\s*yes");

    /** The signals of one posting's text; a {@code null} text says nothing. */
    public static JobSignals of(String text) {
        if (text == null) {
            return new JobSignals(null, List.of(), null);
        }
        // A plain substring search first: it is far cheaper than a case-insensitive regex over every posting.
        String lower = text.toLowerCase(Locale.ROOT);
        Matcher years = YEARS.matcher(text);
        Integer required = lower.contains("year") && years.find() ? Integer.valueOf(years.group(1)) : null;
        List<String> skills = new ArrayList<>();
        for (Skill skill : SKILLS) {
            if (Arrays.stream(skill.words()).anyMatch(lower::contains) && skill.pattern().matcher(text).find()) {
                skills.add(skill.name());
            }
        }
        String sponsorship = !lower.contains("sponsor") ? null
                : NO_SPONSORSHIP.matcher(text).find() ? "no" : YES_SPONSORSHIP.matcher(text).find() ? "yes" : null;
        return new JobSignals(required, List.copyOf(skills), sponsorship);
    }
}
