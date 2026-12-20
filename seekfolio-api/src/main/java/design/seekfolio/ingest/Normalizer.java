package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.Place;
import design.seekfolio.jobs.PostedPrecision;
import design.seekfolio.jobs.Salary;

/**
 * Turns a {@link RawPosting} into a {@link Job}, reproducing what live.js does
 * ({@code base}, {@code safeUrl}, {@code toText}, {@code salaryFromText}) so the
 * frontend's behaviour does not change. {@code NormalizerParityTest} guards that.
 *
 * <p>A posting that cannot be shown is skipped by returning empty, never by throwing: one
 * bad posting must not fail a crawl. Posting content is never logged.
 */
public final class Normalizer {

    private static final Pattern EPOCH_MILLIS = Pattern.compile("\\d{1,18}");
    private static final Pattern HTTPS = Pattern.compile("^https://", Pattern.CASE_INSENSITIVE);

    private final Clock clock;
    private final BiFunction<String, String, Optional<Salary>> salaryParser;

    public Normalizer(Clock clock) {
        this(clock, SalaryParser::fromText);
    }

    /** Test seam: lets a test make the salary parser fail. */
    Normalizer(Clock clock, BiFunction<String, String, Optional<Salary>> salaryParser) {
        this.clock = clock;
        this.salaryParser = salaryParser;
    }

    /** Empty when there is no title or no usable posted time. */
    public Optional<Job> normalize(RawPosting raw) {
        if (raw == null) {
            return Optional.empty();
        }
        // Identity is the natural key and NOT NULL in the table: a posting without it would
        // fail the whole batch it is written in, so it is skipped here instead.
        String id = noNul(raw.id());
        String source = noNul(raw.source());
        String sourceJobId = noNul(raw.sourceJobId());
        String title = noNul(raw.title());
        if (id.isBlank() || source.isBlank() || sourceJobId.isBlank() || title.isBlank()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        Optional<Posted> posted = parsePosted(raw.postedRaw());
        if (posted.isEmpty()) {
            return Optional.empty();
        }
        Instant postedAt = posted.get().at();
        PostedPrecision precision = posted.get().precision();
        if (postedAt.isAfter(now)) {
            // A source can post-date a job. Clamping alone would turn it into a false recent
            // arrival (inside the 24-hour "Popping up now" window), so the precision drops to
            // DATE as well: the source gave no such time.
            postedAt = now;
            precision = PostedPrecision.DATE;
        }

        String location = noNul(raw.location());
        String plain = noNul(raw.descriptionPlain());
        String text = !plain.isEmpty() ? plain : noNul(HtmlToText.convert(noNul(raw.descriptionHtml())));
        String country = effectiveCountry(raw.country(), location);
        Salary salary = salaryOf(raw.statedSalary(), text, country);
        List<String> countries = List.copyOf(CountryResolver.resolveAll(location));
        List<Place> places = placesCovering(PlaceResolver.resolvePlaces(location), country);

        return Optional.of(Job.of(
                id, source, sourceJobId, noNul(raw.company()), title, location,
                noNul(raw.workplace()), raw.foreignHint() || LocationClassifier.isForeignOnly(location), country, countries, places, postedAt, precision,
                safeUrl(noNul(raw.url())), text, salary, raw.sourceUpdatedAt(), now, now, null));
    }

    /**
     * The places, plus a country-only place for the posting's country when the location text did not name
     * it (a country the source stated structurally), so the countries of the places are the job's countries.
     */
    private static List<Place> placesCovering(List<Place> places, String country) {
        if (country == null || places.stream().anyMatch(p -> p.country().equals(country))) {
            return places;
        }
        List<Place> all = new java.util.ArrayList<>(places);
        all.add(new Place(country, null, null));
        return all;
    }

    /**
     * A salary the source stated structurally wins when it is valid. An invalid one is dropped,
     * and the text is NOT parsed instead: the source asserted pay and got it wrong, so a range
     * found elsewhere in the description may be about something else. No pay beats wrong pay.
     * A parser failure never fails the posting: it simply has no salary.
     */
    private Salary salaryOf(Salary stated, String text, String country) {
        if (stated != null) {
            return PayPlausibility.validStated(stated) ? stated : null;
        }
        try {
            return salaryParser.apply(text, country).orElse(null);
        } catch (RuntimeException e) { // never an Error: with bounded patterns it would be a bug to hide
            return null; // deliberately not logged: the message could carry posting content
        }
    }

    /** A valid structured country wins; otherwise the one country the location text names, if any. */
    private static String effectiveCountry(String structured, String location) {
        if (structured != null) {
            String code = structured.strip().toUpperCase(java.util.Locale.ROOT);
            if (code.equals("UK")) {
                code = "GB";
            }
            if (code.matches("[A-Z]{2}")) {
                return code;
            }
        }
        return CountryResolver.resolve(location).orElse(null);
    }

    private record Posted(Instant at, PostedPrecision precision) {
    }

    /**
     * Epoch milliseconds and offset date-times are exact. A date, or a date-time with no
     * offset, gives no hour we can trust, so it becomes the start of that day in UTC with
     * DATE precision rather than a claimed time.
     */
    private static Optional<Posted> parsePosted(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String s = raw.strip();
        try {
            if (EPOCH_MILLIS.matcher(s).matches()) {
                return Optional.of(new Posted(Instant.ofEpochMilli(Long.parseLong(s)), PostedPrecision.TIMESTAMP));
            }
            try {
                return Optional.of(new Posted(OffsetDateTime.parse(s).toInstant(), PostedPrecision.TIMESTAMP));
            } catch (DateTimeParseException notOffset) {
                // fall through to the forms without an offset
            }
            try {
                return Optional.of(new Posted(LocalDateTime.parse(s).toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC),
                        PostedPrecision.DATE));
            } catch (DateTimeParseException notDateTime) {
                // fall through to a bare date
            }
            return Optional.of(new Posted(LocalDate.parse(s).atStartOfDay().toInstant(ZoneOffset.UTC), PostedPrecision.DATE));
        } catch (RuntimeException unparseable) {
            return Optional.empty();
        }
    }

    private static String safeUrl(String url) {
        return url != null && HTTPS.matcher(url).find() ? url : "";
    }

    /** Null becomes "" (the JS output always has strings); U+0000 is removed because PostgreSQL text cannot store it. */
    private static String noNul(String s) {
        return s == null ? "" : s.replace("\u0000", "");
    }
}
