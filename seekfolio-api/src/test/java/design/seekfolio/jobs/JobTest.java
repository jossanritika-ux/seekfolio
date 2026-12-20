package design.seekfolio.jobs;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec §5.2: {@code content_hash} is what lets a crawl skip no-op writes, so the
 * properties that matter are which fields it covers, which it must not cover, and
 * that no two different postings can canonicalize to the same string.
 *
 * <p>The invariant under test is that the hash covers every column except the
 * three lifecycle timestamps and {@code sourceUpdatedAt}. The two parameterized
 * sources below are the two halves of it, so a new hashed column that nobody adds
 * a case for is visible as an asymmetry between them rather than as silence.
 */
class JobTest {

    private static final Instant POSTED = Instant.parse("2026-12-01T09:00:00Z");
    private static final Instant FIRST_SEEN = Instant.parse("2026-12-01T09:05:00Z");
    private static final Instant SOURCE_UPDATED = Instant.parse("2026-12-01T08:55:00Z");
    private static final Salary SALARY = Salary.of(180_000, 220_000, "USD", PayPeriod.YEAR);

    /**
     * A posting differing only in its content fields. Everything a hash must
     * ignore is pinned, so any hash difference is attributable to the one field
     * the caller varied.
     */
    private static Job jobWith(
            String company,
            String title,
            String location,
            String workplace,
            String url,
            String descriptionText,
            Salary salary) {
        return Job.of(
                "gh-figma-4512003",
                // One board, not one provider: "<provider>:<boardToken>".
                "greenhouse:figma",
                "4512003",
                company,
                title,
                location,
                workplace,
                false,
                "US",
                POSTED,
                PostedPrecision.TIMESTAMP,
                url,
                descriptionText,
                salary,
                SOURCE_UPDATED,
                FIRST_SEEN,
                FIRST_SEEN,
                null);
    }

    private static Job baseline() {
        return jobWith("Figma", "Senior Backend Engineer", "San Francisco, CA", "hybrid",
                "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.", SALARY);
    }

    private static Job jobWithCountry(String country) {
        Job b = baseline();
        return Job.of(b.id(), b.source(), b.sourceJobId(), b.company(), b.title(), b.location(), b.workplace(),
                b.foreignOnly(), country, b.postedAt(), b.postedPrecision(), b.url(), b.descriptionText(),
                b.salary(), b.sourceUpdatedAt(), b.firstSeenAt(), b.lastSeenAt(), b.closedAt());
    }

    private static Job jobWithCountries(List<String> countries) {
        Job b = baseline();
        return Job.of(b.id(), b.source(), b.sourceJobId(), b.company(), b.title(), b.location(), b.workplace(),
                b.foreignOnly(), b.country(), countries, b.postedAt(), b.postedPrecision(), b.url(),
                b.descriptionText(), b.salary(), b.sourceUpdatedAt(), b.firstSeenAt(), b.lastSeenAt(), b.closedAt());
    }

    private static Job jobWithPlaces(List<Place> places) {
        Job b = baseline();
        return Job.of(b.id(), b.source(), b.sourceJobId(), b.company(), b.title(), b.location(), b.workplace(),
                b.foreignOnly(), b.country(), b.countries(), places, b.postedAt(), b.postedPrecision(), b.url(),
                b.descriptionText(), b.salary(), b.sourceUpdatedAt(), b.firstSeenAt(), b.lastSeenAt(), b.closedAt());
    }

    /** The baseline posting with only its three non-text hashed fields varied. */
    private static Job baselineWith(boolean foreignOnly, Instant postedAt, PostedPrecision precision) {
        Job b = baseline();
        return Job.of(b.id(), b.source(), b.sourceJobId(), b.company(), b.title(), b.location(),
                b.workplace(), foreignOnly, b.country(), postedAt, precision, b.url(), b.descriptionText(),
                b.salary(), b.sourceUpdatedAt(), b.firstSeenAt(), b.lastSeenAt(), b.closedAt());
    }

    /** One case per hashed field, each changing that field and nothing else. */
    private static Stream<Arguments> postingsDifferingInOneHashedField() {
        return Stream.of(
                Arguments.of("company", jobWith("Globex", "Senior Backend Engineer",
                        "San Francisco, CA", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.", SALARY)),
                Arguments.of("title", jobWith("Figma", "Staff Backend Engineer",
                        "San Francisco, CA", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.", SALARY)),
                Arguments.of("location", jobWith("Figma", "Senior Backend Engineer",
                        "New York, NY", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.", SALARY)),
                Arguments.of("workplace", jobWith("Figma", "Senior Backend Engineer",
                        "San Francisco, CA", "remote",
                        "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.", SALARY)),
                Arguments.of("url", jobWith("Figma", "Senior Backend Engineer",
                        "San Francisco, CA", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/9999999", "Build the thing.", SALARY)),
                Arguments.of("descriptionText", jobWith("Figma", "Senior Backend Engineer",
                        "San Francisco, CA", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/4512003",
                        "Build the thing. Now with on-call.", SALARY)),
                Arguments.of("salary.min", jobWith("Figma", "Senior Backend Engineer",
                        "San Francisco, CA", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.",
                        Salary.of(190_000, 220_000, "USD", PayPeriod.YEAR))),
                Arguments.of("salary.max", jobWith("Figma", "Senior Backend Engineer",
                        "San Francisco, CA", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.",
                        Salary.of(180_000, 260_000, "USD", PayPeriod.YEAR))),
                Arguments.of("salary.currency", jobWith("Figma", "Senior Backend Engineer",
                        "San Francisco, CA", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.",
                        Salary.of(180_000, 220_000, "CAD", PayPeriod.YEAR))),
                Arguments.of("salary.period", jobWith("Figma", "Senior Backend Engineer",
                        "San Francisco, CA", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.",
                        Salary.of(180_000, 220_000, "USD", PayPeriod.MONTH))),
                Arguments.of("salary.period (unspecified)", jobWith("Figma", "Senior Backend Engineer",
                        "San Francisco, CA", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.",
                        Salary.of(180_000, 220_000, "USD", PayPeriod.UNSPECIFIED))),
                Arguments.of("salary (absent)", jobWith("Figma", "Senior Backend Engineer",
                        "San Francisco, CA", "hybrid",
                        "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.", null)),
                // The UI reads all three: foreignOnly drives filtering, and
                // postedAt with postedPrecision drives the 24-hour window.
                Arguments.of("country", jobWithCountry("CA")),
                Arguments.of("country (present versus absent)", jobWithCountry(null)),
                Arguments.of("countries", jobWithCountries(List.of("CA"))),
                Arguments.of("places (added)", jobWithPlaces(List.of(new Place("US", "California", "San Francisco")))),
                Arguments.of("places (region)", jobWithPlaces(List.of(new Place("US", "California", null)))),
                Arguments.of("places (city)", jobWithPlaces(List.of(new Place("US", null, "California")))),
                Arguments.of("foreignOnly", baselineWith(true, POSTED, PostedPrecision.TIMESTAMP)),
                Arguments.of("postedAt",
                        baselineWith(false, POSTED.plusSeconds(3600), PostedPrecision.TIMESTAMP)),
                Arguments.of("postedPrecision", baselineWith(false, POSTED, PostedPrecision.DATE)));
    }

    /**
     * One case per field the hash must ignore. Dropping any of these into the
     * hash means a crawl rewrites rows nothing has changed about.
     */
    private static Stream<Arguments> postingsDifferingInOneExcludedField() {
        Job b = baseline();
        return Stream.of(
                Arguments.of("lastSeenAt", new Job(b.id(), b.source(), b.sourceJobId(), b.company(),
                        b.title(), b.location(), b.workplace(), b.foreignOnly(), b.country(), b.countries(), b.places(), b.postedAt(),
                        b.postedPrecision(), b.url(), b.descriptionText(), b.salary(),
                        b.sourceUpdatedAt(), b.contentHash(), b.firstSeenAt(),
                        FIRST_SEEN.plusSeconds(86_400), b.closedAt())),
                Arguments.of("sourceUpdatedAt", Job.of(b.id(), b.source(), b.sourceJobId(), b.company(),
                        b.title(), b.location(), b.workplace(), b.foreignOnly(), b.country(), b.countries(), b.places(), b.postedAt(),
                        b.postedPrecision(), b.url(), b.descriptionText(), b.salary(),
                        SOURCE_UPDATED.plusSeconds(3600), b.firstSeenAt(), b.lastSeenAt(), b.closedAt())),
                Arguments.of("firstSeenAt", Job.of(b.id(), b.source(), b.sourceJobId(), b.company(),
                        b.title(), b.location(), b.workplace(), b.foreignOnly(), b.country(), b.countries(), b.places(), b.postedAt(),
                        b.postedPrecision(), b.url(), b.descriptionText(), b.salary(),
                        b.sourceUpdatedAt(), FIRST_SEEN.minusSeconds(3600), b.lastSeenAt(), b.closedAt())),
                Arguments.of("closedAt", Job.of(b.id(), b.source(), b.sourceJobId(), b.company(),
                        b.title(), b.location(), b.workplace(), b.foreignOnly(), b.country(), b.countries(), b.places(), b.postedAt(),
                        b.postedPrecision(), b.url(), b.descriptionText(), b.salary(),
                        b.sourceUpdatedAt(), b.firstSeenAt(), b.lastSeenAt(),
                        FIRST_SEEN.plusSeconds(172_800))));
    }

    @Test
    void subMicrosecondPrecisionIsTruncatedBeforeHashing() {
        Instant nanos = Instant.parse("2026-12-01T09:00:00.123456789Z");
        Instant micros = Instant.parse("2026-12-01T09:00:00.123456Z");
        Job b = baseline();
        java.util.function.Function<Instant, Job> at = t -> Job.of(b.id(), b.source(), b.sourceJobId(),
                b.company(), b.title(), b.location(), b.workplace(), b.foreignOnly(), b.country(), t,
                b.postedPrecision(), b.url(), b.descriptionText(), b.salary(), t, t, t, t);

        assertThat(at.apply(nanos).contentHash()).isEqualTo(at.apply(micros).contentHash());
        assertThat(at.apply(nanos)).isEqualTo(at.apply(micros));
    }

    @Test
    void contentHashIsStableAcrossEqualContent() {
        assertThat(baseline().contentHash()).isEqualTo(baseline().contentHash());
    }

    @ParameterizedTest(name = "{0} changed")
    @MethodSource("postingsDifferingInOneHashedField")
    void contentHashChangesWhenAnyHashedFieldChanges(String field, Job changed) {
        assertThat(changed.contentHash())
                .as("a changed %s must be written, so it must change the hash", field)
                .isNotEqualTo(baseline().contentHash());
    }

    @ParameterizedTest(name = "{0} changed")
    @MethodSource("postingsDifferingInOneExcludedField")
    void contentHashIgnoresFieldsOutsideTheContent(String field, Job changed) {
        assertThat(changed.contentHash())
                .as("%s must not force a write — re-seeing an unchanged posting is a no-op", field)
                .isEqualTo(baseline().contentHash());
    }

    @Test
    void contentHashIsNotAmbiguousAcrossFieldBoundaries() {
        // Both canonicalize to "AcmeStaff" if the fields are concatenated without
        // a separator, so this is the pair that forces FIELD_SEPARATOR to exist.
        Job splitOneWay = jobWith("Acme", "Staff", "Remote", "remote", "", "d", null);
        Job splitAnother = jobWith("AcmeStaff", "", "Remote", "remote", "", "d", null);

        assertThat(splitAnother.contentHash())
                .as("field boundaries must survive concatenation")
                .isNotEqualTo(splitOneWay.contentHash());
    }

    @Test
    void contentHashDistinguishesAnAbsentFieldFromAnEmptyOne() {
        Job unstated = jobWith("Acme", "Staff Engineer", null, "remote", "", "d", null);
        Job statedEmpty = jobWith("Acme", "Staff Engineer", "", "remote", "", "d", null);

        assertThat(statedEmpty.contentHash())
                .as("null and the empty string are different content")
                .isNotEqualTo(unstated.contentHash());
    }

    @Test
    void contentHashIsASha256HexDigest() {
        assertThat(baseline().contentHash())
                .as("a swapped digest algorithm must not pass unnoticed")
                .matches("[0-9a-f]{64}");
    }

    @Test
    void salaryAmountsDifferingOnlyInScaleHashEqual() {
        Job a = jobWith("Figma", "Senior Backend Engineer", "San Francisco, CA", "hybrid",
                "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.",
                new Salary(new java.math.BigDecimal("22.5"), new java.math.BigDecimal("28.750"), "USD", PayPeriod.HOUR));
        Job b = jobWith("Figma", "Senior Backend Engineer", "San Francisco, CA", "hybrid",
                "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.",
                new Salary(new java.math.BigDecimal("22.50"), new java.math.BigDecimal("28.75"), "USD", PayPeriod.HOUR));

        assertThat(a.salary()).isEqualTo(b.salary());
        assertThat(a.contentHash()).isEqualTo(b.contentHash());
    }

    @Test
    void salaryRoundsHalfUpToTwoDecimals() {
        Salary s = new Salary(new java.math.BigDecimal("22.505"), new java.math.BigDecimal("30"), "USD", PayPeriod.HOUR);
        assertThat(s.min()).isEqualByComparingTo("22.51");
        assertThat(s.min().scale()).isEqualTo(2);
        assertThat(s.max().scale()).isEqualTo(2);
    }

    @Test
    void salaryIsNullWhenNotStated() {
        Job job = jobWith("Figma", "Senior Backend Engineer", "San Francisco, CA", "hybrid",
                "https://boards.greenhouse.io/figma/jobs/4512003", "Build the thing.", null);

        assertThat(job.salary()).isNull();
        assertThat(job.contentHash()).isNotBlank();
    }
}
