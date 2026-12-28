package design.seekfolio.jobs;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import design.seekfolio.jobs.JobResponse.Item;

/**
 * The Jobs page's filters, sort and paging, applied to the items of the list already held in memory. It follows
 * the rules of the site's {@code live.js} ({@code matchesTitle}, {@code placeOk}, {@code fitFor}); change both
 * together.
 */
public final class JobSearch {

    static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_TERMS = 50;
    private static final int MAX_HIDDEN = 2000;

    private static final Pattern SOFTWARE = ci("software.*\\b(engineer|developer)\\b");
    private static final Pattern MANAGER = ci("\\bmanager\\b");
    private static final Pattern STAFF = ci("\\b(staff|principal)\\b");
    private static final Pattern SENIOR = ci("\\b(senior|sr\\.?|lead)\\b");
    private static final Pattern ENTRY = ci("\\b(junior|jr\\.?|intern|associate|new grad|early career)\\b");

    private static Pattern ci(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }

    /**
     * The visitor's fit rules. The "most rules fit" order reads all but the last three; those are the deal-breakers
     * (see {@link DealBreakers}), which leave postings out whatever the order. An absent flag is off, so a page that
     * does not send them gets every posting, as before.
     */
    public record Rules(String level, Integer years, String location, Integer salaryFloor, List<String> skills,
            boolean sponsorNeeded, boolean hideOnsite, boolean hideNoSalary, boolean hideAgencies) {

        public Rules(String level, Integer years, String location, Integer salaryFloor, List<String> skills,
                boolean sponsorNeeded) {
            this(level, years, location, salaryFloor, skills, sponsorNeeded, false, false, false);
        }
    }

    /** What the page asks for. Every field is optional. {@code sinceHours} keeps only recent postings. */
    public record Query(List<String> titles, String q, String country, String region, String city, String sort,
            Integer page, Integer pageSize, Integer sinceHours, List<String> hidden, Rules rules) {
    }

    public record Result(int total, int page, List<Item> jobs) {
    }

    /** Where custom must-have skills are looked up; the store's index once the application has started. */
    private static volatile CustomSkills.Index index = CustomSkills.NONE;

    private JobSearch() {
    }

    static void use(CustomSkills.Index next) {
        index = next == null ? CustomSkills.NONE : next;
    }

    public static Result run(List<Item> items, Query query, Instant now) {
        return run(items, query, now, index);
    }

    /**
     * As {@link #run(List, Query, Instant)}, with custom must-have skills looked up in {@code skillIndex}. A search
     * with more than {@link CustomSkills#MAX_SKILLS} must-have skills, or one longer than
     * {@link CustomSkills#MAX_LENGTH} characters, is refused with a 400.
     */
    static Result run(List<Item> items, Query query, Instant now, CustomSkills.Index skillIndex) {
        if (query.rules() != null) {
            CustomSkills.check(query.rules().skills());
        }
        List<String> titles = terms(query.titles());
        String words = lower(query.q());
        String country = lower(query.country());
        String region = lower(query.region());
        String city = lower(query.city());
        Set<String> hidden = new HashSet<>(query.hidden() == null ? List.of()
                : query.hidden().stream().filter(Objects::nonNull).limit(MAX_HIDDEN).toList());

        List<Item> found = new ArrayList<>();
        for (Item item : items) {
            if (!hidden.contains(item.id()) && titleMatches(item.title(), titles)
                    && placeMatches(item, country, region, city)
                    && (words.isEmpty() || lower(item.title() + " " + item.company() + " " + item.location()).contains(words))
                    && recent(item.posted(), query.sinceHours(), now) && DealBreakers.passes(item, query.rules())) {
                found.add(item);
            }
        }

        Comparator<Item> newest = Comparator.comparing((Item item) -> posted(item.posted())).reversed();
        if ("fit".equals(query.sort()) && query.rules() != null) {
            Skills skills = Skills.of(terms(query.rules().skills()), skillIndex);
            record Scored(Item item, int fit, int miss) {
            }
            found = found.stream().map(item -> {
                int[] score = score(item, query.rules(), skills);
                return new Scored(item, score[0], score[1]);
            }).sorted(Comparator.comparingInt((Scored s) -> -s.fit()).thenComparingInt(Scored::miss)
                    .thenComparing(Scored::item, newest)).map(Scored::item).toList();
        } else {
            found.sort(newest);
        }

        int size = query.pageSize() == null ? 10 : Math.clamp(query.pageSize(), 1, MAX_PAGE_SIZE);
        int pages = Math.max(1, (found.size() + size - 1) / size);
        int page = query.page() == null ? 1 : Math.clamp(query.page(), 1, pages);
        int from = (page - 1) * size;
        return new Result(found.size(), page, List.copyOf(found.subList(from, Math.min(found.size(), from + size))));
    }

    private static List<String> terms(List<String> values) {
        return values == null ? List.of()
                : values.stream().filter(v -> v != null && !v.isBlank()).limit(MAX_TERMS).toList();
    }

    private static String lower(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    private static boolean titleMatches(String title, List<String> titles) {
        if (titles.isEmpty()) {
            return true;
        }
        String lowered = lower(title);
        return titles.stream().anyMatch(wanted -> switch (wanted) {
            case "Software Engineer" -> SOFTWARE.matcher(title).find();
            case "Manager" -> MANAGER.matcher(title).find();
            default -> lowered.contains(wanted.toLowerCase(Locale.ROOT));
        });
    }

    private static boolean placeMatches(Item item, String country, String region, String city) {
        if (country.isEmpty()) {
            return true;
        }
        List<String> countries = item.countries() != null ? item.countries()
                : item.country() == null ? List.of() : List.of(item.country());
        if (countries.stream().noneMatch(c -> lower(c).equals(country))) {
            return false;
        }
        if (region.isEmpty() && city.isEmpty()) {
            return true;
        }
        return item.places() != null && item.places().stream().anyMatch(place -> lower(place.country()).equals(country)
                && (region.isEmpty() || lower(place.region()).equals(region))
                && (city.isEmpty() || lower(place.city()).equals(city)));
    }

    private static Instant posted(String posted) {
        if (posted == null) {
            return Instant.EPOCH;
        }
        try {
            return posted.length() == 10 ? LocalDate.parse(posted).atStartOfDay().toInstant(ZoneOffset.UTC)
                    : Instant.parse(posted);
        } catch (DateTimeParseException e) {
            return Instant.EPOCH;
        }
    }

    /** A date with no time only counts in windows of days, and not when it is dated today. */
    private static boolean recent(String posted, Integer hours, Instant now) {
        if (hours == null) {
            return true;
        }
        if (posted != null && posted.length() == 10
                && (hours <= 24 || posted.equals(LocalDate.ofInstant(now, ZoneOffset.UTC).toString()))) {
            return false;
        }
        return Duration.between(posted(posted), now).compareTo(Duration.ofHours(hours)) <= 0;
    }

    /** {@code {rules that fit, rules that do not}}; a rule the posting says nothing about counts as neither. */
    /**
     * The must-have skills of one search: the built-in ones (read from each posting's signals) and, for each custom
     * one, the ids of the postings that name it ({@code null}: not known now).
     */
    private record Skills(List<String> builtIn, List<Set<String>> custom) {

        static Skills of(List<String> names, CustomSkills.Index skillIndex) {
            List<String> builtIn = new ArrayList<>();
            List<Set<String>> custom = new ArrayList<>();
            for (String name : names) {
                String known = JobSignals.builtInSkill(name);
                if (known != null) {
                    builtIn.add(known);
                } else {
                    custom.add(skillIndex.idsMentioning(name.strip()));
                }
            }
            return new Skills(List.copyOf(builtIn), custom);
        }

        /** Fits, misses, or {@code null} when a custom skill cannot be known and nothing else misses. */
        Boolean fits(Item item) {
            if (!item.signals().skills().containsAll(builtIn)) {
                return false;
            }
            boolean unknown = false;
            for (Set<String> ids : custom) {
                if (ids == null) {
                    unknown = true;
                } else if (!ids.contains(item.id())) {
                    return false;
                }
            }
            return unknown ? null : true;
        }
    }

    private static int[] score(Item item, Rules rules, Skills skills) {
        int[] score = new int[2];
        String title = item.title();
        String level = STAFF.matcher(title).find() ? "Staff" : SENIOR.matcher(title).find() ? "Senior"
                : ENTRY.matcher(title).find() ? "Entry" : null;
        if (level != null) {
            add(score, level.equals(rules.level()));
        }
        Integer years = item.signals().yearsRequired();
        if (years != null) {
            add(score, rules.years() != null && years <= rules.years());
        }
        String where = lower(item.location() + " " + item.workplace());
        boolean remote = where.contains("remote");
        boolean hybrid = where.contains("hybrid");
        boolean onsite = where.contains("onsite") || where.contains("on-site");
        boolean fits;
        boolean misses;
        switch (rules.location() == null ? "" : rules.location()) {
            case "Remote only" -> {
                fits = remote;
                misses = hybrid || onsite;
            }
            case "Remote or hybrid" -> {
                fits = remote || hybrid;
                misses = onsite;
            }
            case "Hybrid" -> {
                fits = hybrid;
                misses = remote || onsite;
            }
            default -> {
                fits = onsite;
                misses = remote;
            }
        }
        if (fits || misses) {
            add(score, fits);
        }
        if (item.salary() != null) {
            add(score, rules.salaryFloor() != null
                    && item.salary().max().doubleValue() >= rules.salaryFloor());
        }
        Boolean skillsFit = skills.fits(item);
        if (skillsFit != null) {
            add(score, skillsFit);
        }
        String sponsorship = item.signals().sponsorship();
        if (rules.sponsorNeeded() && sponsorship != null) {
            add(score, sponsorship.equals("yes"));
        }
        return score;
    }

    private static void add(int[] score, boolean fits) {
        score[fits ? 0 : 1]++;
    }
}
