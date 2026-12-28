package design.seekfolio.jobs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The keywords of one posting, worked out from its own text without any model or outside service:
 * the sections that say what the job asks for, RAKE-style phrases of one to three words from them, and
 * a TF-IDF rank against the open postings (the document frequencies come from the caller, see
 * {@link KeywordService}). Pure: no store, no clock, so every step is tested on synthetic text.
 *
 * <p>Phrases are compared in one normal form, which {@code tailor-keywords.js} repeats for the resume's
 * lines: lower case, apostrophes dropped, every other character but {@code a-z 0-9 + #} a space (so a
 * hyphen and a space are the same), and a simple plural taken off each word.
 */
final class PostingKeywords {

    static final String REQUIRED = "required";
    static final String PREFERRED = "preferred";
    static final String OTHER = "other";
    private static final String DROP = "drop";

    /** A phrase found in the kept text. {@code term} is what the document frequency is counted on. */
    record Candidate(String phrase, String key, String term, String section, double weight, boolean skill) {
    }

    /** One ranked keyword, as the endpoint sends it. */
    record Keyword(String phrase, double score, String section) {
    }

    /** A line of the posting that was kept, with the kind of section it is in. */
    record Line(String text, String section) {
    }

    private PostingKeywords() {
    }

    // ---- sections ----------------------------------------------------------------------------

    private static final Pattern PREFERRED_HEAD = Pattern.compile(
            "^(?:preferred|desired|bonus|nice[ -]to[ -]haves?|pluses|it'?s a plus|extra credit|ways to stand out|good to have)\\b.*");
    private static final Pattern REQUIRED_HEAD = Pattern.compile(
            "^(?:(?:minimum|basic|required|key|your|essential|core)\\s+)?(?:requirements|qualifications|skills|must[ -]haves?)\\b.*"
                    + "|^what (?:you'?ll|you will|you) (?:bring|need)\\b.*"
                    + "|^what we'?re looking for\\b.*|^what we are looking for\\b.*"
                    + "|^you (?:have|bring|are|might be a good fit|may be a good fit|could be a good fit)\\b.*"
                    + "|^about you\\b.*|^who you are\\b.*|^you'?ll (?:be a great fit|thrive)\\b.*");
    private static final Pattern OTHER_HEAD = Pattern.compile(
            "^(?:(?:key|core|primary|main) )?responsibilities\\b.*"
                    + "|^what (?:you'?ll|you will) (?:do|work on|be doing|own)\\b.*"
                    + "|^(?:the|your|this) role\\b.*|^about (?:the|this) (?:role|job|team|position)\\b.*"
                    + "|^in this role\\b.*|^day[ -]to[ -]day\\b.*|^the opportunity\\b.*|^your impact\\b.*|^duties\\b.*");
    private static final Pattern DROP_HEAD = Pattern.compile(
            "^(?:benefits|perks|compensation|pay|salary|total rewards|equal (?:employment )?opportunit\\w*|eeo|accommodations?"
                    + "|privacy|locations?|how to apply|application process|why (?:join|work)|what we offer|we offer"
                    + "|our (?:benefits|values|culture|commitment|mission)|diversity|inclusion|working at|life at)\\b.*"
                    + "|^about (?!you\\b|the role\\b|this role\\b|the job\\b|the team\\b|the position\\b).{1,40}$");

    /** A line, whatever section it is in, that is about pay, benefits, equal opportunity or privacy. */
    private static final Pattern DROP_LINE = Pattern.compile(
            "equal (?:employment )?opportunit|regardless of|sexual orientation|gender identity|national origin|veteran"
                    + "|disabilit|reasonable accommodation|e-?verify|401\\(?k|health insurance|dental|vision insurance"
                    + "|paid time off|\\bpto\\b|parental leave|salary|compensation|pay range|base pay|\\$\\s?\\d"
                    + "|\\bequity\\b|benefits|privacy (?:policy|notice)|personal data|background check",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern MARKUP = Pattern.compile("^[\\s#*_>•·\\-–—]+|[\\s*_:]+$");

    /** The section a line heads, or {@code null} when it is not a heading. */
    static String headingKind(String line) {
        String t = MARKUP.matcher(line.replace('’', '\'')).replaceAll("").toLowerCase(Locale.ROOT).strip();
        if (t.isEmpty() || t.length() > 60 || t.split("\\s+").length > 8 || t.endsWith(".")) {
            return null;
        }
        if (PREFERRED_HEAD.matcher(t).matches()) {
            return PREFERRED;
        }
        if (REQUIRED_HEAD.matcher(t).matches()) {
            return REQUIRED;
        }
        if (OTHER_HEAD.matcher(t).matches()) {
            return OTHER;
        }
        return DROP_HEAD.matcher(t).matches() ? DROP : null;
    }

    /**
     * The lines that say what the job is and asks for, each with its section. With no heading at all the
     * whole text counts as {@code other}. Either way a line about pay, benefits, equal opportunity or
     * privacy is left out.
     */
    static List<Line> keptLines(String text) {
        List<Line> kept = new ArrayList<>();
        if (text == null) {
            return kept;
        }
        String section = OTHER;
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty()) {
                continue;
            }
            String head = headingKind(line);
            if (head != null) {
                section = head;
                continue;
            }
            if (!section.equals(DROP) && !DROP_LINE.matcher(line).find()) {
                kept.add(new Line(line, section));
            }
        }
        return kept;
    }

    // ---- candidates --------------------------------------------------------------------------

    private static final Set<String> STOPWORDS = Set.of(
            "a", "about", "above", "after", "again", "against", "all", "also", "am", "an", "and", "any", "are", "as", "at",
            "be", "because", "been", "before", "being", "below", "between", "both", "but", "by", "can", "could", "did",
            "do", "does", "doing", "down", "during", "each", "either", "else", "etc", "ever", "every", "few", "for",
            "from", "further", "get", "had", "has", "have", "having", "he", "her", "here", "hers", "him", "his", "how",
            "i", "if", "in", "into", "is", "it", "its", "just", "like", "may", "me", "might", "more", "most", "much",
            "must", "my", "need", "no", "nor", "not", "now", "of", "off", "on", "once", "one", "only", "or", "other",
            "our", "ours", "out", "over", "own", "per", "same", "she", "should", "so", "some", "such", "than", "that",
            "the", "their", "them", "then", "there", "these", "they", "this", "those", "through", "to", "too", "under",
            "until", "up", "upon", "us", "very", "via", "was", "we", "were", "what", "when", "where", "whether", "which",
            "while", "who", "whom", "why", "will", "with", "within", "without", "would", "you", "your", "yours",
            "youll", "youre", "youve", "youd", "weve", "theyre", "dont", "doesnt", "isnt",
            "able", "ideally", "including", "include", "includes", "e", "g", "eg", "ie", "plus", "least", "two", "three",
            "four", "five", "six", "seven", "eight", "nine", "ten", "several", "many", "new", "make", "makes", "making",
            "help", "helps", "helping", "want", "wants", "looking", "join", "joining", "based", "using", "use", "used",
            "across", "around", "along", "always", "often", "really", "truly", "already", "together", "everything");

    /** Words every posting uses, which say nothing about this one. */
    private static final Set<String> GENERIC = Set.of(
            "experience", "ability", "strong", "team", "work", "role", "skill", "year", "knowledge", "understanding",
            "excellent", "great", "good", "bonus", "preferred", "required", "requirement", "qualification",
            "responsibility", "opportunity", "candidate", "company", "job", "position", "ideal", "proven", "track",
            "record", "demonstrated", "passion", "passionate", "love", "related", "relevant", "equivalent", "degree",
            "bachelor", "master", "field", "similar", "solid", "deep", "familiarity", "familiar", "comfortable", "high",
            "highly", "level", "best", "world", "class", "people", "thing", "way", "day", "time", "environment", "fast",
            "paced", "minimum", "basic", "senior", "junior", "lead", "working", "worked", "build", "building",
            "awesome", "exciting", "impact", "impactful", "successful", "success", "self", "starter",
            "hand", "hands", "on", "plus", "nice", "applicant", "employee", "employer", "hire", "hiring", "apply",
            "please", "salary", "benefit", "remote", "hybrid", "onsite", "office", "full", "part", "contract",
            "partner", "closely", "ensure", "drive", "driving", "deliver", "delivering", "support", "supporting",
            "responsible", "key", "various", "variety", "range", "wide", "multiple", "other", "etc", "well",
            "share", "result", "effectively", "effective", "independently", "excited", "eager", "motivated", "detail", "oriented");

    /** Place words that are not in a posting's own location but are in many postings. */
    private static final Set<String> PLACES = Set.of(
            "usa", "america", "american", "canada", "europe", "emea", "apac", "latam", "uk", "london", "berlin", "dublin",
            "paris", "amsterdam", "toronto", "vancouver", "seattle", "york", "francisco", "san", "bay", "area", "austin",
            "boston", "chicago", "denver", "los", "angeles", "india", "bangalore", "singapore", "tokyo", "sydney",
            "global", "worldwide", "nationwide", "state", "states", "united", "city", "hq", "headquarters");

    private static final Pattern FRAGMENT_BREAK = Pattern.compile("[,;:!?()\\[\\]{}\"“”|•·–—/]|\\.(?=\\s|$)|\\s-\\s");
    private static final Pattern NOT_WORD = Pattern.compile("[^a-z0-9+#]+");
    private static final Pattern APOSTROPHE = Pattern.compile("['’]");

    /**
     * The skill table of {@link JobSignals} (the posting's {@code signals}), as keywords: the phrase the
     * page shows and matches, and the text the document frequency is counted on. In {@link JobSignals}
     * order; a posting that names one always gets it as a candidate.
     */
    private static final Map<String, String[]> SKILL_TERMS = skillTerms();

    private static Map<String, String[]> skillTerms() {
        Map<String, String[]> m = new LinkedHashMap<>();
        m.put("Figma", new String[] {"figma", "figma"});
        m.put("Interaction design", new String[] {"interaction design", "interaction design"});
        m.put("Prototyping", new String[] {"prototyping", "prototyp"});
        m.put("Design systems", new String[] {"design systems", "design system"});
        m.put("Accessibility (WCAG)", new String[] {"accessibility", "accessibility"});
        m.put("Usability testing", new String[] {"usability testing", "usability"});
        m.put("User research", new String[] {"user research", "user research"});
        m.put("Wireframing", new String[] {"wireframing", "wirefram"});
        m.put("Visual design", new String[] {"visual design", "visual design"});
        m.put("Cross-functional collaboration", new String[] {"cross-functional", "cross functional"});
        m.put("A/B testing", new String[] {"a/b testing", "a b test"});
        m.put("SQL", new String[] {"sql", "sql"});
        m.put("B2B SaaS", new String[] {"b2b saas", "saas"});
        return Collections.unmodifiableMap(m);
    }

    /** Words of a text in the normal form (see the class comment), plurals taken off. */
    static List<String> words(String text) {
        String t = NOT_WORD.matcher(APOSTROPHE.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("")).replaceAll(" ").strip();
        List<String> out = new ArrayList<>();
        if (t.isEmpty()) {
            return out;
        }
        for (String w : t.split(" ")) {
            out.add(stem(w));
        }
        return out;
    }

    /** The normal form of a phrase: its {@link #words} joined by one space. */
    static String normalise(String text) {
        return String.join(" ", words(text));
    }

    /** A simple plural off: "-ies" to "-y", "-(s|x|ch|sh)es" to the stem, a final "s" off, not "-ss/-us/-is/-ics". */
    static String stem(String w) {
        if (w.length() <= 3 || !w.endsWith("s")) {
            return w;
        }
        if (w.endsWith("ies")) {
            return w.substring(0, w.length() - 3) + "y";
        }
        if (w.endsWith("sses") || w.endsWith("xes") || w.endsWith("ches") || w.endsWith("shes")) {
            return w.substring(0, w.length() - 2);
        }
        if (w.endsWith("ss") || w.endsWith("us") || w.endsWith("is") || w.endsWith("ics")) {
            return w;
        }
        return w.substring(0, w.length() - 1);
    }

    private static boolean breaks(String word) {
        return word.length() < 2 || STOPWORDS.contains(word) || GENERIC.contains(word) || word.matches("[0-9+#]+")
                || word.matches("\\d+(?:k|yr|yrs|th|st|nd|rd)?");
    }

    private static int rank(String section) {
        return switch (section) {
            case REQUIRED -> 3;
            case PREFERRED -> 2;
            default -> 1;
        };
    }

    static double boost(String section) {
        return switch (section) {
            case REQUIRED -> 1.5;
            case PREFERRED -> 1.2;
            default -> 1.0;
        };
    }

    /** Words that may not be in a phrase: the company's name and the posting's location, plus common places. */
    private static Set<String> excludedWords(String company, String location) {
        Set<String> out = new HashSet<>(PLACES);
        for (String part : new String[] {company, location}) {
            if (part != null) {
                for (String w : words(part)) {
                    if (w.length() >= 2 && !STOPWORDS.contains(w)) {
                        out.add(w);
                    }
                }
            }
        }
        return out;
    }

    /**
     * Up to {@code max} candidate phrases of the posting, the known skills it names first and then the
     * rest by weight. A phrase's weight is how often it occurs in the kept text, each occurrence counted
     * at its section's boost.
     */
    static List<Candidate> candidates(String text, String company, String location, int max) {
        List<Line> lines = keptLines(text);
        Set<String> excluded = excludedWords(company, location);
        Map<String, double[]> weight = new LinkedHashMap<>(); // key -> {weight, best section rank}
        for (Line line : lines) {
            for (String fragment : FRAGMENT_BREAK.split(line.text())) {
                List<String> run = new ArrayList<>();
                for (String w : words(fragment)) {
                    // The company's name and places split a phrase the way a stopword does.
                    if (breaks(w) || excluded.contains(w)) {
                        emit(run, line.section(), weight);
                        run = new ArrayList<>();
                    } else {
                        run.add(w);
                    }
                }
                emit(run, line.section(), weight);
            }
        }
        List<Candidate> skills = new ArrayList<>();
        StringBuilder kept = new StringBuilder();
        lines.forEach(l -> kept.append(l.text()).append('\n'));
        for (String name : JobSignals.of(kept.toString()).skills()) {
            String[] terms = SKILL_TERMS.get(name);
            String key = normalise(terms[0]);
            if (words(terms[0]).stream().anyMatch(excluded::contains)) {
                continue;
            }
            String section = OTHER;
            int count = 0;
            for (Line line : lines) {
                if (JobSignals.of(line.text()).skills().contains(name)) {
                    count++;
                    section = rank(line.section()) > rank(section) ? line.section() : section;
                }
            }
            double[] found = weight.remove(key);
            double w = Math.max(found == null ? 0 : found[0], Math.max(1, count) * boost(section));
            skills.add(new Candidate(terms[0], key, terms[1], section, w, true));
        }
        List<Candidate> rest = new ArrayList<>();
        // A piece of a known skill ("testing" of "a/b testing") is that skill, already a candidate.
        List<List<String>> skillWords = skills.stream().map(c -> List.of(c.key().split(" "))).toList();
        weight.keySet().removeIf(key -> skillWords.stream()
                .anyMatch(w -> Collections.indexOfSubList(w, List.of(key.split(" "))) >= 0));
        weight.forEach((key, v) -> rest.add(new Candidate(key, key, key, v[1] == 3 ? REQUIRED : v[1] == 2 ? PREFERRED : OTHER,
                v[0], false)));
        // Longer phrases first among equals: a multi-word phrase says more than any one of its words.
        rest.sort(Comparator.comparingDouble((Candidate c) -> -c.weight() * (1 + 0.5 * (c.key().split(" ").length - 1)))
                .thenComparing(Candidate::key));
        List<Candidate> out = new ArrayList<>(skills.subList(0, Math.min(skills.size(), max)));
        for (Candidate c : rest) {
            if (out.size() >= max) {
                break;
            }
            out.add(c);
        }
        return out;
    }

    /** A run of up to three words is one phrase; a longer one gives its two- and three-word pieces. */
    private static void emit(List<String> run, String section, Map<String, double[]> weight) {
        if (run.isEmpty()) {
            return;
        }
        if (run.size() <= 3) {
            add(String.join(" ", run), section, weight);
            return;
        }
        for (int n = 2; n <= 3; n++) {
            for (int i = 0; i + n <= run.size(); i++) {
                add(String.join(" ", run.subList(i, i + n)), section, weight);
            }
        }
    }

    private static void add(String key, String section, Map<String, double[]> weight) {
        double[] v = weight.computeIfAbsent(key, k -> new double[] {0, 0});
        v[0] += boost(section);
        v[1] = Math.max(v[1], rank(section));
    }

    // ---- ranking -----------------------------------------------------------------------------

    /** {@code ln((N+1)/(df+1)) + 1}: a phrase every posting uses still counts a little. */
    static double idf(int open, int df) {
        return Math.log((open + 1.0) / (df + 1.0)) + 1.0;
    }

    /**
     * The top {@code top} candidates by weight times idf, scores divided by the best one (so 1.0 is the
     * top keyword). A phrase inside a longer kept phrase whose score is close (within 25%) or higher is
     * dropped in favour of the longer one. A candidate with no document frequency counts as {@code df 0}.
     */
    static List<Keyword> rank(List<Candidate> candidates, Map<String, Integer> df, int open, int top) {
        record Scored(Candidate c, double raw, List<String> words) {
        }
        List<Scored> scored = new ArrayList<>();
        for (Candidate c : candidates) {
            int d = df.getOrDefault(c.term(), 0);
            scored.add(new Scored(c, c.weight() * idf(Math.max(open, d), d), List.of(c.key().split(" "))));
        }
        scored.sort(Comparator.comparingDouble((Scored s) -> -s.raw()).thenComparing(s -> s.c().key()));
        List<Scored> kept = new ArrayList<>();
        for (Scored s : scored) {
            boolean inLonger = scored.stream().anyMatch(o -> o.words().size() > s.words().size()
                    && Collections.indexOfSubList(o.words(), s.words()) >= 0 && s.raw() <= o.raw() * 1.25);
            if (!inLonger) {
                kept.add(s);
            }
        }
        List<Keyword> out = new ArrayList<>();
        double best = kept.isEmpty() ? 1 : kept.get(0).raw();
        for (Scored s : kept.subList(0, Math.min(top, kept.size()))) {
            out.add(new Keyword(s.c().phrase(), Math.round(s.raw() / best * 1000) / 1000.0, s.c().section()));
        }
        return out;
    }
}
