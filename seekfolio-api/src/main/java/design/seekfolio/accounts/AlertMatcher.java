package design.seekfolio.accounts;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import design.seekfolio.accounts.SavedSearch.Filters;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Place;
import design.seekfolio.jobs.Salary;
import design.seekfolio.shared.TitleFamilies;
import org.springframework.stereotype.Component;

/**
 * Decides whether a job is one a saved search is looking for, with the rules the Jobs page applies to the
 * same data: a title chip is a case-insensitive substring (with the two chips the page gives their own
 * expression, {@code Software Engineer} and {@code Manager}), a country is one of the job's countries, a
 * state or city must belong to one place of the job together with the country (a job with no places never
 * passes a place filter), and a work mode is read from the location and workplace text. A family is the
 * crawl's own rule for the family ({@link TitleFamilies}). Everything is plain comparison: a filter value
 * is never compiled as a pattern, so none can be a pattern that hangs the run. Not web-only: the crawl
 * process runs the alerts.
 *
 * <p>A pay floor is met only by a stated yearly USD range whose top reaches it (the one pay the page
 * compares); a job with no stated pay, or pay in another currency or period, does not meet it, because
 * nothing says it would.
 */
@Component
final class AlertMatcher {

    private static final Pattern SOFTWARE_ENGINEER = Pattern.compile("software.*\\b(engineer|developer)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MANAGER = Pattern.compile("\\bmanager\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ON_SITE = Pattern.compile("on-?site");

    private final TitleFamilies families;

    AlertMatcher(TitleFamilies families) {
        this.families = families;
    }

    /** Whether the job satisfies every field the search sets. */
    boolean matches(SavedSearch search, Job job) {
        Filters f = search.filters();
        return titleOk(f.titles(), job.title())
                && familyOk(f.families(), job.title())
                && placeOk(f, job)
                && workModeOk(f.workMode(), job)
                && payOk(f.minPay(), job.salary());
    }

    /** Whether any of the searches matches the job. */
    boolean matchesAny(List<SavedSearch> searches, Job job) {
        return searches.stream().anyMatch(search -> matches(search, job));
    }

    /**
     * Lower-cased words of which a title that {@link #matches} the {@code titles} chips contains at least one: each
     * chip itself, and for the two chips with their own expression the word that expression cannot match without.
     * A store can keep to these titles before anything else is compared.
     */
    static List<String> titleWords(List<String> titles) {
        return titles.stream().map(chip -> switch (chip) {
            case "Software Engineer" -> "software";
            case "Manager" -> "manager";
            default -> chip.toLowerCase(Locale.ROOT);
        }).distinct().toList();
    }

    private static boolean titleOk(List<String> titles, String title) {
        if (titles.isEmpty()) {
            return true;
        }
        String text = title == null ? "" : title;
        String lower = text.toLowerCase(Locale.ROOT);
        return titles.stream().anyMatch(chip -> switch (chip) {
            case "Software Engineer" -> SOFTWARE_ENGINEER.matcher(text).find();
            case "Manager" -> MANAGER.matcher(text).find();
            default -> lower.contains(chip.toLowerCase(Locale.ROOT));
        });
    }

    private boolean familyOk(List<String> wanted, String title) {
        return wanted.isEmpty() || wanted.stream().anyMatch(family -> families.fits(family, title));
    }

    private static boolean placeOk(Filters f, Job job) {
        if (f.countries().isEmpty() && f.regions().isEmpty() && f.cities().isEmpty()) {
            return true;
        }
        if (!f.countries().isEmpty() && job.countries().stream().noneMatch(c -> contains(f.countries(), c))
                && (job.country() == null || !contains(f.countries(), job.country()))) {
            return false;
        }
        if (f.regions().isEmpty() && f.cities().isEmpty()) {
            return true;
        }
        return job.places().stream().anyMatch(place -> placeFits(f, place));
    }

    private static boolean placeFits(Filters f, Place place) {
        return (f.countries().isEmpty() || contains(f.countries(), place.country()))
                && (f.regions().isEmpty() || (place.region() != null && containsIgnoreCase(f.regions(), place.region())))
                && (f.cities().isEmpty() || (place.city() != null && containsIgnoreCase(f.cities(), place.city())));
    }

    private static boolean workModeOk(String mode, Job job) {
        if (mode == null) {
            return true;
        }
        String where = ((job.location() == null ? "" : job.location()) + " " + (job.workplace() == null ? "" : job.workplace()))
                .toLowerCase(Locale.ROOT);
        return switch (mode) {
            case "remote" -> where.contains("remote");
            case "hybrid" -> where.contains("hybrid");
            case "onsite" -> ON_SITE.matcher(where).find();
            default -> false;
        };
    }

    private static boolean payOk(BigDecimal minPay, Salary salary) {
        if (minPay == null) {
            return true;
        }
        return salary != null && "USD".equals(salary.currency()) && salary.period() == PayPeriod.YEAR
                && salary.max().compareTo(minPay) >= 0;
    }

    private static boolean contains(List<String> codes, String code) {
        return code != null && codes.stream().anyMatch(c -> c.equalsIgnoreCase(code));
    }

    private static boolean containsIgnoreCase(List<String> names, String name) {
        return names.stream().anyMatch(n -> n.equalsIgnoreCase(name));
    }
}
