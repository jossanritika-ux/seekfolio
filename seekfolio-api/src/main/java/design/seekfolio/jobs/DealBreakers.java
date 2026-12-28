package design.seekfolio.jobs;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import design.seekfolio.jobs.JobResponse.Item;

/**
 * The deal-breakers under "More rules" on the fit rules: each one that is on hides postings from the search entirely.
 * It follows the site's {@code deal-breakers.js}; change both together ({@code tools/deal-breakers.test.mjs} checks
 * that the two agency lists are the same).
 */
final class DealBreakers {

    /**
     * Staffing and recruiting agencies, matched against a posting's company name as a whole name, ignoring case and
     * extra spaces: "Hays" hides "HAYS" but not "Haystack".
     */
    static final List<String> AGENCIES = List.of(
            "Adecco", "Aerotek", "Apex Systems", "Beacon Hill", "Beacon Hill Staffing Group", "Collabera", "CyberCoders",
            "Hays", "Insight Global", "Jobot", "Kelly Services", "Kforce", "Manpower", "ManpowerGroup",
            "Motion Recruitment", "Randstad", "Robert Half", "TEKsystems", "Vaco");

    private static final Set<String> NAMES = AGENCIES.stream().map(DealBreakers::name).collect(Collectors.toUnmodifiableSet());

    private DealBreakers() {
    }

    private static String name(String company) {
        return company == null ? "" : company.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    static boolean isAgency(String company) {
        return NAMES.contains(name(company));
    }

    /** Any stated pay, a range or a single figure, in any currency. */
    static boolean hasPay(Item item) {
        return item.pay() != null || item.salary() != null;
    }

    /** Known to be on-site and nothing else; hybrid, remote and a posting that does not say are kept. */
    static boolean onsiteOnly(Item item) {
        String where = (item.location() + " " + item.workplace()).toLowerCase(Locale.ROOT);
        boolean onsite = where.contains("onsite") || where.contains("on-site");
        return onsite && !where.contains("remote") && !where.contains("hybrid");
    }

    /** False when a deal-breaker that is on hides the posting; {@code null} rules hide nothing. */
    static boolean passes(Item item, JobSearch.Rules rules) {
        if (rules == null) {
            return true;
        }
        return !(rules.hideOnsite() && onsiteOnly(item)) && !(rules.hideNoSalary() && !hasPay(item))
                && !(rules.hideAgencies() && isAgency(item.company()));
    }
}
