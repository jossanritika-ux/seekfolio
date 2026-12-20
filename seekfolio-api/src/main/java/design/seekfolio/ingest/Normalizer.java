package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.regex.Pattern;

import design.seekfolio.jobs.Job;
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

    public Normalizer(Clock clock) {
        this.clock = clock;
    }

    /** Empty when there is no title or no usable posted time. */
    public Optional<Job> normalize(RawPosting raw) {
        if (raw == null || raw.title() == null || raw.title().isBlank()) {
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

        String location = orEmpty(raw.location());
        String text = raw.descriptionPlain() != null && !raw.descriptionPlain().isEmpty()
                ? raw.descriptionPlain() : HtmlToText.convert(raw.descriptionHtml());
        Salary salary = raw.statedSalary() != null ? raw.statedSalary() : SalaryParser.fromText(text).orElse(null);

        return Optional.of(Job.of(
                raw.id(), raw.source(), raw.sourceJobId(), orEmpty(raw.company()), raw.title(), location,
                orEmpty(raw.workplace()), LocationClassifier.isForeignOnly(location), postedAt, precision,
                safeUrl(raw.url()), text, salary, raw.sourceUpdatedAt(), now, now, null));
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

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
