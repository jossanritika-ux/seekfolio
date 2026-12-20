package design.seekfolio.ingest;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What one host's robots.txt lets this crawler fetch (RFC 9309 subset): the group that names
 * our product token, else the {@code *} group; {@code Allow} and {@code Disallow} with {@code *}
 * and {@code $}; the longest matching rule wins and {@code Allow} wins a tie.
 */
final class RobotsRules {

    /** The product token robots.txt names this crawler by. */
    static final String AGENT = "seekfolio";

    private static final int MAX_LINES = 5_000;
    private static final int MAX_RULE = 512;

    private record Rule(boolean allow, Pattern pattern, int length) {
    }

    private final List<Rule> rules;

    private RobotsRules(List<Rule> rules) {
        this.rules = rules;
    }

    /** Everything allowed: no robots.txt, or an empty one. */
    static RobotsRules allowAll() {
        return new RobotsRules(List.of());
    }

    /** Nothing allowed: robots.txt could not be read. */
    static RobotsRules disallowAll() {
        return new RobotsRules(List.of(new Rule(false, Pattern.compile("^/"), 1)));
    }

    static RobotsRules parse(String text) {
        List<Rule> specific = new ArrayList<>();
        List<Rule> general = new ArrayList<>();
        boolean sawSpecific = false;
        boolean inSpecific = false;
        boolean inGeneral = false;
        boolean groupHasRules = false;
        String[] lines = text.split("\r\n|\r|\n", MAX_LINES + 1);
        for (int i = 0; i < Math.min(lines.length, MAX_LINES); i++) {
            String line = lines[i];
            int hash = line.indexOf('#');
            if (hash >= 0) {
                line = line.substring(0, hash);
            }
            int colon = line.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String field = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).strip();
            switch (field) {
                case "user-agent" -> {
                    if (groupHasRules) { // a user-agent line after rules starts a new group
                        inSpecific = false;
                        inGeneral = false;
                        groupHasRules = false;
                    }
                    String agent = value.toLowerCase(Locale.ROOT);
                    if (agent.equals("*")) {
                        inGeneral = true;
                    } else if (!agent.isEmpty() && agent.equals(AGENT)) {
                        inSpecific = true;
                        sawSpecific = true;
                    }
                }
                case "allow", "disallow" -> {
                    groupHasRules = true;
                    if (value.isEmpty() || value.length() > MAX_RULE) {
                        continue; // "Disallow:" with no path allows everything; an absurd rule is ignored
                    }
                    Rule rule = new Rule(field.equals("allow"), compile(value), value.length());
                    if (inSpecific) {
                        specific.add(rule);
                    }
                    if (inGeneral) {
                        general.add(rule);
                    }
                }
                default -> {
                }
            }
        }
        return new RobotsRules(sawSpecific ? specific : general);
    }

    /** Whether the crawler may fetch {@code pathAndQuery} (e.g. {@code /v1/boards?x=1}). */
    boolean allows(String pathAndQuery) {
        String target = pathAndQuery.isEmpty() ? "/" : pathAndQuery;
        Rule best = null;
        for (Rule rule : rules) {
            if (!rule.pattern().matcher(target).find()) {
                continue;
            }
            if (best == null || rule.length() > best.length() || rule.length() == best.length() && rule.allow()) {
                best = rule;
            }
        }
        return best == null || best.allow();
    }

    /** A robots path pattern as an anchored regex: {@code *} is any run, a trailing {@code $} the end. */
    private static Pattern compile(String path) {
        boolean anchored = path.endsWith("$");
        String body = anchored ? path.substring(0, path.length() - 1) : path;
        StringBuilder regex = new StringBuilder("^");
        String[] parts = body.split("\\*", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                regex.append(".*");
            }
            regex.append(Pattern.quote(parts[i]));
        }
        if (anchored) {
            regex.append('$');
        }
        return Pattern.compile(regex.toString());
    }
}
