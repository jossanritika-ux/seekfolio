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
 * the sections that say what the job asks for, the skills and tools of a curated vocabulary
 * ({@link SkillVocabulary}) they name, a few RAKE-style noun phrases of one to three words, and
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

    static final String SKILL = "skill";
    static final String PHRASE = "phrase";

    /**
     * A skill of the vocabulary or a phrase found in the kept text. {@code term} is what the document
     * frequency is counted on; {@code aliases} are a skill's other names.
     */
    record Candidate(String phrase, String key, String term, String section, double weight, boolean skill,
            List<String> aliases) {

        Candidate(String phrase, String key, String term, String section, double weight, boolean skill) {
            this(phrase, key, term, section, weight, skill, List.of());
        }
    }

    /**
     * One ranked keyword, as the endpoint sends it. {@code kind} is {@code skill} (a name of the
     * vocabulary, shown as written there) or {@code phrase}; {@code aliases} are a skill's other names,
     * which the browser matches against the resume too (empty for a phrase).
     */
    record Keyword(String phrase, double score, String section, String kind, List<String> aliases) {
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
            "share", "result", "effectively", "effective", "independently", "excited", "eager", "motivated", "detail", "oriented",
            "engineer", "engineering", "background");

    /** Place words that are not in a posting's own location but are in many postings. */
    private static final Set<String> PLACES = Set.of(
            "usa", "america", "american", "canada", "europe", "emea", "apac", "latam", "uk", "london", "berlin", "dublin",
            "paris", "amsterdam", "toronto", "vancouver", "seattle", "york", "francisco", "san", "bay", "area", "austin",
            "boston", "chicago", "denver", "los", "angeles", "india", "bangalore", "singapore", "tokyo", "sydney",
            "global", "worldwide", "nationwide", "state", "states", "united", "city", "hq", "headquarters");

    private static final Pattern FRAGMENT_BREAK = Pattern.compile("[,;:!?()\\[\\]{}\"“”|•·–—/]|\\.(?=\\s|$)|\\s-\\s");
    private static final Pattern NOT_WORD = Pattern.compile("[^a-z0-9+#]+");
    private static final Pattern APOSTROPHE = Pattern.compile("['’]");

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

    /** How often a phrase or skill occurs in the kept text, and where. */
    private static final class Tally {
        double weight;
        int rank;
        int count;
        boolean listed;
        SkillVocabulary.Variant variant;

        void add(String section, boolean bullet) {
            weight += boost(section);
            rank = Math.max(rank, rank(section));
            count++;
            listed |= bullet && !section.equals(OTHER);
        }

        String section() {
            return rank == 3 ? REQUIRED : rank == 2 ? PREFERRED : OTHER;
        }
    }

    /** A bulleted or numbered line. */
    private static final Pattern BULLET = Pattern.compile("^(?:[-*•·▪◦‣]|\\d{1,2}[.)])\\s*");

    /**
     * Up to {@code max} candidates of the posting: the skills of {@link SkillVocabulary} it names, by
     * weight, then at most {@link #PHRASE_CANDIDATES} other phrases that pass {@link #nounPhrase}, by
     * weight. A weight is how often the skill or phrase occurs in the kept text, each occurrence counted at
     * its section's boost. A skill's words are not part of any phrase (the skill splits the phrase), and a
     * skill is left out when the company's name is in it.
     */
    static List<Candidate> candidates(String text, String company, String location, int max) {
        List<Line> lines = keptLines(text);
        Set<String> excluded = excludedWords(company, location);
        Set<String> companyWords = excludedWords(company, null);
        companyWords.removeAll(PLACES);
        SkillVocabulary vocabulary = SkillVocabulary.standard();
        StringBuilder all = new StringBuilder();
        lines.forEach(l -> all.append(l.text()).append('\n'));
        List<SkillVocabulary.Skill> present = vocabulary.present(all.toString());
        Map<SkillVocabulary.Skill, Tally> skillTally = new LinkedHashMap<>();
        Map<String, Tally> phraseTally = new LinkedHashMap<>();
        for (Line line : lines) {
            boolean bullet = BULLET.matcher(line.text()).find();
            StringBuilder masked = new StringBuilder(line.text());
            for (SkillVocabulary.Hit hit : vocabulary.find(line.text(), present)) {
                // A skill splits a phrase the way punctuation does.
                for (int i = hit.start(); i < hit.end(); i++) {
                    masked.setCharAt(i, i == hit.start() ? '|' : ' ');
                }
                Tally t = skillTally.computeIfAbsent(hit.skill(), s -> new Tally());
                t.add(line.section(), bullet);
                if (t.variant == null) {
                    t.variant = hit.variant();
                }
            }
            for (String fragment : FRAGMENT_BREAK.split(masked)) {
                List<String> run = new ArrayList<>();
                for (String w : words(fragment)) {
                    // The company's name and places split a phrase the way a stopword does.
                    if (breaks(w) || excluded.contains(w)) {
                        emit(run, line.section(), bullet, phraseTally);
                        run = new ArrayList<>();
                    } else {
                        run.add(w);
                    }
                }
                emit(run, line.section(), bullet, phraseTally);
            }
        }
        List<Candidate> skills = new ArrayList<>();
        List<List<String>> skillWords = new ArrayList<>();
        skillTally.forEach((skill, t) -> {
            List<String> names = new ArrayList<>(skill.aliases());
            names.add(skill.name());
            if (names.stream().flatMap(n -> words(n).stream()).anyMatch(companyWords::contains)) {
                return;
            }
            names.forEach(n -> skillWords.add(words(n)));
            skills.add(new Candidate(skill.name(), normalise(skill.name()), t.variant.term(), t.section(), t.weight, true,
                    skill.aliases()));
        });
        skills.sort(Comparator.comparingDouble((Candidate c) -> -c.weight()).thenComparing(Candidate::key));
        List<Candidate> rest = new ArrayList<>();
        phraseTally.forEach((key, t) -> {
            List<String> w = List.of(key.split(" "));
            // A piece of a known skill ("testing" of "a/b testing") is that skill, already a candidate.
            boolean inSkill = skillWords.stream().anyMatch(s -> Collections.indexOfSubList(s, w) >= 0);
            if (!inSkill && (t.count >= 2 || t.listed) && nounPhrase(w)) {
                rest.add(new Candidate(key, key, key, t.section(), t.weight, false));
            }
        });
        // Longer phrases first among equals: a multi-word phrase says more than any one of its words.
        rest.sort(Comparator.comparingDouble((Candidate c) -> -c.weight() * (1 + 0.5 * (c.key().split(" ").length - 1)))
                .thenComparing(Candidate::key));
        List<Candidate> out = new ArrayList<>(skills.subList(0, Math.min(skills.size(), max)));
        for (Candidate c : rest.subList(0, Math.min(rest.size(), PHRASE_CANDIDATES))) {
            if (out.size() >= max) {
                break;
            }
            out.add(c);
        }
        return out;
    }

    // ---- the noun-phrase filter --------------------------------------------------------------

    /** Phrases outside the vocabulary whose document frequency is looked up, at most. */
    static final int PHRASE_CANDIDATES = 15;

    /** Phrases outside the vocabulary returned, at most, always after every skill. */
    static final int MAX_PHRASES = 5;

    /** Verbs a job ad starts its sentences with. A phrase may not start or end with one, in any form. */
    private static final Set<String> VERBS = Set.of(
            "deploy", "train", "build", "develop", "design", "drive", "lead", "work", "ensure", "deliver", "support", "create",
            "manage", "own", "write", "run", "ship", "collaborate", "partner", "define", "implement", "maintain",
            "improve", "scale", "solve", "apply", "translate", "communicate", "mentor", "influence", "shape",
            "establish", "analyze", "analyse", "evaluate", "identify", "enable", "optimize", "optimise", "integrate",
            "operate", "architect", "execute", "launch", "grow", "conduct", "contribute", "champion", "foster",
            "leverage", "provide", "oversee", "coordinate", "review", "craft", "empower", "iterate", "investigate",
            "explore", "understand", "learn", "tackle", "bring", "take", "play", "serve", "set", "act", "seek",
            "thrive", "operating", "capable", "focus", "turn", "go", "keep", "find", "think", "move", "lift", "align",
            "advocate", "prioritize", "prioritise", "spend", "join", "hire", "engage", "enjoy", "excel", "succeed",
            "become", "stay", "achieve", "accelerate", "transform", "address", "handle", "process", "measure",
            "monitor", "test", "debug", "fix", "troubleshoot", "automate", "streamline", "facilitate", "present",
            "report", "document", "plan", "research");

    /** Adjectives a fragment of a sentence starts or ends with ("complex tactical defense", "safe system capable"). */
    private static final Set<String> ADJECTIVES = Set.of(
            "complex", "safe", "critical", "large", "small", "big", "modern", "novel", "advanced", "diverse",
            "dynamic", "rapid", "quick", "hard", "difficult", "challenging", "interesting", "meaningful", "real",
            "actual", "early", "late", "next", "future", "current", "existing", "internal", "external", "entire",
            "whole", "unique", "major", "significant", "top", "core", "primary", "main", "robust", "reliable",
            "secure", "efficient", "innovative", "creative", "technical", "tactical", "strategic", "specialized",
            "specialised", "cutting", "leading", "emerging", "growing", "scalable", "able", "capable", "important",
            "necessary", "complete", "simple", "easy", "free", "open", "fresh", "true", "first", "last", "certain",
            "specific", "general", "common", "daily", "weekly", "annual", "ready", "available", "possible", "likely",
            "mission", "end", "low", "deep", "wide", "broad", "long", "short", "better", "extensive");

    private static final Pattern ADJECTIVE_ENDING = Pattern.compile(".*(?:able|ible|ive|ous|ful|al|ly)$");

    /**
     * Whether a phrase outside the vocabulary reads as a noun phrase: two or three words, the first not a
     * verb, an adjective or a past participle ("specialized"), the last not a verb, an adjective or a word
     * ending in -able/-ible/-ive/-ous/-ful/-al/-ly.
     *
     * <p>One word is never enough. A single noun the vocabulary does not have is a generic one ("agent",
     * "page", "communication"): on its own it says nothing about this posting, and the skill it came from
     * ("LLM agents") or the phrase it came from ("pricing page") is a keyword already.
     */
    static boolean nounPhrase(List<String> words) {
        if (words.size() < 2 || words.size() > 3) {
            return false;
        }
        String first = words.get(0);
        String last = words.get(words.size() - 1);
        if (isVerb(first) || ADJECTIVES.contains(first) || (first.length() > 4 && first.endsWith("ed"))) {
            return false;
        }
        return !isVerb(last) && !ADJECTIVES.contains(last) && !ADJECTIVE_ENDING.matcher(last).matches();
    }

    /** A verb of {@link #VERBS} as written or with -ing or -ed ("building", "created", "running"). */
    private static boolean isVerb(String w) {
        if (VERBS.contains(w)) {
            return true;
        }
        for (String end : new String[] {"ing", "ed"}) {
            if (w.endsWith(end) && w.length() > end.length() + 1) {
                String base = w.substring(0, w.length() - end.length());
                String undoubled = base.length() > 2 && base.charAt(base.length() - 1) == base.charAt(base.length() - 2)
                        ? base.substring(0, base.length() - 1) : base;
                if (VERBS.contains(base) || VERBS.contains(base + "e") || VERBS.contains(undoubled)) {
                    return true;
                }
            }
        }
        return w.endsWith("d") && VERBS.contains(w.substring(0, w.length() - 1));
    }

    /** A run of up to three words is one phrase; a longer one gives its two- and three-word pieces. */
    private static void emit(List<String> run, String section, boolean bullet, Map<String, Tally> weight) {
        if (run.isEmpty()) {
            return;
        }
        if (run.size() <= 3) {
            add(String.join(" ", run), section, bullet, weight);
            return;
        }
        for (int n = 2; n <= 3; n++) {
            for (int i = 0; i + n <= run.size(); i++) {
                add(String.join(" ", run.subList(i, i + n)), section, bullet, weight);
            }
        }
    }

    private static void add(String key, String section, boolean bullet, Map<String, Tally> tally) {
        tally.computeIfAbsent(key, k -> new Tally()).add(section, bullet);
    }

    // ---- ranking -----------------------------------------------------------------------------

    /** {@code ln((N+1)/(df+1)) + 1}: a phrase every posting uses still counts a little. */
    static double idf(int open, int df) {
        return Math.log((open + 1.0) / (df + 1.0)) + 1.0;
    }

    /**
     * The top {@code top} candidates by weight times idf: every skill first, then at most
     * {@link #MAX_PHRASES} phrases. Scores are divided by the best skill's (by the best phrase's when
     * there is no skill), so 1.0 is the top keyword, and a phrase never scores above the last skill. A
     * phrase inside a longer kept phrase whose score is close (within 25%) or higher is dropped in favour
     * of the longer one. A candidate with no document frequency counts as {@code df 0}.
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
        List<Scored> skills = new ArrayList<>();
        List<Scored> phrases = new ArrayList<>();
        for (Scored s : scored) {
            if (s.c().skill()) {
                skills.add(s);
                continue;
            }
            boolean inLonger = scored.stream().anyMatch(o -> !o.c().skill() && o.words().size() > s.words().size()
                    && Collections.indexOfSubList(o.words(), s.words()) >= 0 && s.raw() <= o.raw() * 1.25);
            if (!inLonger) {
                phrases.add(s);
            }
        }
        List<Keyword> out = new ArrayList<>();
        double best = !skills.isEmpty() ? skills.get(0).raw() : phrases.isEmpty() ? 1 : phrases.get(0).raw();
        double ceiling = 1.0;
        for (Scored s : skills.subList(0, Math.min(top, skills.size()))) {
            ceiling = Math.round(s.raw() / best * 1000) / 1000.0;
            out.add(new Keyword(s.c().phrase(), ceiling, s.c().section(), SKILL, s.c().aliases()));
        }
        int room = Math.min(MAX_PHRASES, top - out.size());
        for (Scored s : phrases.subList(0, Math.max(0, Math.min(room, phrases.size())))) {
            double score = Math.min(ceiling, Math.round(s.raw() / best * 1000) / 1000.0);
            out.add(new Keyword(s.c().phrase(), score, s.c().section(), PHRASE, List.of()));
        }
        return out;
    }
}
