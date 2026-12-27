package design.seekfolio.jobs;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

/**
 * The wire shape of {@code GET /api/jobs} (spec §4.1): what {@code live.js} consumes, plus the
 * additive {@code boardCount} (how many boards are configured), {@code pay}, {@code country},
 * {@code countries} and {@code places} (never null, empty when none; each place a country, a region and a city, the last two may be null) and {@code logoDomain} (the company's website host, from the
 * board's configuration) and {@code signals} (what the text says about years of experience, skills and sponsorship; the
 * text itself is served per posting, see {@link JobTextResponse}). A field that has no value is {@code null}, never absent,
 * and nothing outside this list (raw payloads, hashes, source ids, {@code closedAt}) is exposed.
 */
@JsonInclude(Include.ALWAYS)
public record JobResponse(
        String fetchedAt,
        int boardCount,
        List<String> failedSources,
        List<Item> jobs) {

    /**
     * One posting. {@code foreign} is the name {@code live.js} already reads. The posting's text is not here:
     * {@code signals} carries what the list needs from it, and {@code GET /api/jobs/{id}} serves the text.
     */
    @JsonInclude(Include.ALWAYS)
    public record Item(
            String id,
            String company,
            String title,
            String location,
            String workplace,
            boolean foreign,
            String country,
            List<String> countries,
            List<Place> places,
            String posted,
            String postedPrecision,
            String url,
            JobSignals signals,
            LegacySalary salary,
            Pay pay,
            String logoDomain) {

        static Item from(Job job, String logoDomain) {
            return from(job, logoDomain, JobSignals.of(job.descriptionText()));
        }

        static Item from(Job job, String logoDomain, JobSignals signals) {
            Salary pay = job.salary();
            boolean yearlyDollars = pay != null && "USD".equals(pay.currency()) && pay.period() == PayPeriod.YEAR;
            return new Item(
                    job.id(), job.company(), job.title(), job.location(), job.workplace(), job.foreignOnly(),
                    job.country(), job.countries(), job.places(), posted(job), job.postedPrecision() == null ? null : job.postedPrecision().name(),
                    job.url(), signals,
                    yearlyDollars ? new LegacySalary(amount(pay.min()), amount(pay.max())) : null,
                    pay == null ? null : new Pay(amount(pay.min()), amount(pay.max()), pay.currency(), pay.period().name()),
                    logoDomain);
        }

        /** A date-only source is sent as {@code YYYY-MM-DD}, which is what live.js tests for; otherwise an instant. */
        private static String posted(Job job) {
            if (job.postedAt() == null) {
                return null;
            }
            if (job.postedPrecision() == PostedPrecision.DATE) {
                return LocalDate.ofInstant(job.postedAt(), ZoneOffset.UTC).toString();
            }
            return job.postedAt().truncatedTo(ChronoUnit.MILLIS).toString();
        }
    }

    /** The yearly-USD range the current frontend reads; {@code salary} is {@code null} for any other pay. */
    public record LegacySalary(BigDecimal min, BigDecimal max) {
    }

    public record Pay(BigDecimal min, BigDecimal max, String currency, String period) {
    }

    /** Up to two decimals, no trailing zeros and never an exponent: {@code 150000} and {@code 22.5}. */
    private static BigDecimal amount(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
