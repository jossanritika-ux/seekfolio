package design.seekfolio.ingest;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Which postings are worth keeping, decided by title: the enabled families of
 * {@code seekfolio.ingest.families} (design, tech, sales, marketing). A title is kept when it fits any
 * enabled family, that is when one of the family's include expressions finds a match in it and none of
 * its exclude expressions does. Matching is case-insensitive and unanchored.
 *
 * <p>The expressions were checked when the properties were bound, so building this cannot fail on them.
 */
public final class JobFamilies {

    private final List<Compiled> enabled;
    private final boolean legacyFreshExtras;

    private record Compiled(List<Pattern> include, List<Pattern> exclude) {

        boolean fits(String title) {
            return include.stream().anyMatch(p -> p.matcher(title).find())
                    && exclude.stream().noneMatch(p -> p.matcher(title).find());
        }
    }

    public JobFamilies(IngestProperties properties) {
        this(properties.families(), properties.legacyFreshExtras());
    }

    private JobFamilies(IngestProperties.Families families, boolean legacyFreshExtras) {
        List<Compiled> out = new ArrayList<>();
        for (IngestProperties.Family family : List.of(families.design(), families.tech(), families.sales(),
                families.marketing())) {
            if (family.enabled()) {
                out.add(new Compiled(compile(family.include()), compile(family.exclude())));
            }
        }
        this.enabled = List.copyOf(out);
        this.legacyFreshExtras = legacyFreshExtras;
    }

    /**
     * The rule live.js had before families existed: design titles, plus fresh titles of any kind. For the
     * parity tests, whose goldens were captured from live.js, and for adapters built without properties.
     */
    public static JobFamilies legacy() {
        return new JobFamilies(new IngestProperties(List.of(), null, null, null, null, null, null, true));
    }

    /** Whether a posting with this title is kept. A null title reads as the text "null", as it does in JS. */
    public boolean matches(String title) {
        String t = title == null ? "null" : title;
        return enabled.stream().anyMatch(c -> c.fits(t));
    }

    /** Whether a posting of any title is also kept when it is under 24 hours old (see {@link IngestProperties}). */
    public boolean legacyFreshExtras() {
        return legacyFreshExtras;
    }

    private static List<Pattern> compile(List<String> expressions) {
        return expressions.stream().map(e -> Pattern.compile(e, Pattern.CASE_INSENSITIVE)).toList();
    }
}
