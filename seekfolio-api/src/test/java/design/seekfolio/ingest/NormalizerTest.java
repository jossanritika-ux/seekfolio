package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.PostedPrecision;
import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class NormalizerTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");
    private static final Normalizer NORMALIZER = new Normalizer(Clock.fixed(NOW, ZoneOffset.UTC));

    private static RawPosting raw(String posted) {
        return new RawPosting("gh-figma-4512003", "greenhouse:figma", "4512003", "Figma", "Product Designer",
                "Seattle, WA", "", posted, "https://boards.greenhouse.io/figma/jobs/4512003",
                null, "<p>Design things.</p>", null, Instant.parse("2026-12-18T08:00:00Z"), null, null);
    }

    private static RawPosting withUrl(String url) {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        return new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(), r.location(),
                r.workplace(), r.postedRaw(), url, r.descriptionPlain(), r.descriptionHtml(), r.statedSalary(), r.sourceUpdatedAt(), null, null);
    }

    private static RawPosting withTitle(String title) {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        return new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), title, r.location(),
                r.workplace(), r.postedRaw(), r.url(), r.descriptionPlain(), r.descriptionHtml(), r.statedSalary(), r.sourceUpdatedAt(), null, null);
    }

    private static Job normalized(RawPosting raw) {
        Optional<Job> job = NORMALIZER.normalize(raw);
        assertThat(job).isPresent();
        return job.get();
    }

    @Test
    void copiesIdentityThroughAndStampsLifecycleFromTheClock() {
        Job job = normalized(raw("2026-12-09T12:00:00+00:00"));
        assertThat(job.id()).isEqualTo("gh-figma-4512003");
        assertThat(job.source()).isEqualTo("greenhouse:figma");
        assertThat(job.sourceJobId()).isEqualTo("4512003");
        assertThat(job.sourceUpdatedAt()).isEqualTo(Instant.parse("2026-12-18T08:00:00Z"));
        assertThat(job.firstSeenAt()).isEqualTo(NOW);
        assertThat(job.lastSeenAt()).isEqualTo(NOW);
        assertThat(job.closedAt()).isNull();
        assertThat(job.descriptionText()).isEqualTo("Design things.");
        assertThat(job.contentHash()).isNotBlank();
    }

    @Test
    void timestampWithOffsetKeepsTheInstantAndTimestampPrecision() {
        Job job = normalized(raw("2026-09-24T13:48:22-04:00"));
        assertThat(job.postedAt()).isEqualTo(Instant.parse("2026-09-24T17:48:22Z"));
        assertThat(job.postedPrecision()).isEqualTo(PostedPrecision.TIMESTAMP);
    }

    @Test
    void epochMillisecondsAreATimestamp() {
        Job job = normalized(raw("1796817600000"));
        assertThat(job.postedAt()).isEqualTo(Instant.ofEpochMilli(1796817600000L));
        assertThat(job.postedPrecision()).isEqualTo(PostedPrecision.TIMESTAMP);
    }

    @Test
    void dateOnlyPostingGetsDatePrecisionAtStartOfDayUtc() {
        Job job = normalized(raw("2026-12-09"));
        assertThat(job.postedAt()).isEqualTo(Instant.parse("2026-12-09T00:00:00Z"));
        assertThat(job.postedPrecision()).isEqualTo(PostedPrecision.DATE);
    }

    @Test
    void datetimeWithoutOffsetNeverClaimsAnHour() {
        Job job = normalized(raw("2026-12-19T09:00:00"));
        assertThat(job.postedAt()).isEqualTo(Instant.parse("2026-12-19T00:00:00Z"));
        assertThat(job.postedPrecision()).isEqualTo(PostedPrecision.DATE);
    }

    @Test
    void futureDatedPostingIsClampedToNowWithDatePrecision() {
        // Precision DATE keeps a clamped posting out of the 24-hour "Popping up now" window
        // and stops it reading as "landed minutes ago": the source gave no such time.
        Job job = normalized(raw("2026-12-26T12:00:00+00:00"));
        assertThat(job.postedAt()).isEqualTo(NOW);
        assertThat(job.postedPrecision()).isEqualTo(PostedPrecision.DATE);
    }

    @Test
    void futureEpochAndFutureDateOnlyAreClampedToo() {
        assertThat(normalized(raw("1797940800000")).postedAt()).isEqualTo(NOW);
        Job tomorrow = normalized(raw("2026-12-20"));
        assertThat(tomorrow.postedAt()).isEqualTo(NOW);
        assertThat(tomorrow.postedPrecision()).isEqualTo(PostedPrecision.DATE);
    }

    @Test
    void postedExactlyNowIsNotFuture() {
        Job job = normalized(raw("2026-12-19T12:00:00+00:00"));
        assertThat(job.postedAt()).isEqualTo(NOW);
        assertThat(job.postedPrecision()).isEqualTo(PostedPrecision.TIMESTAMP);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "yesterday", "2026-13-45", "12/09/2026", "99999999999999999999999"})
    void missingOrUnparseablePostedSkipsThePostingWithoutThrowing(String posted) {
        assertThat(NORMALIZER.normalize(raw(posted))).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "\t"})
    void blankTitleSkipsThePosting(String title) {
        assertThat(NORMALIZER.normalize(withTitle(title))).isEmpty();
    }

    private static RawPosting withIdentity(String id, String source, String sourceJobId) {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        return new RawPosting(id, source, sourceJobId, r.company(), r.title(), r.location(), r.workplace(),
                r.postedRaw(), r.url(), r.descriptionPlain(), r.descriptionHtml(), null, null, null, null);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "\u0000"})
    void missingOrBlankIdSourceOrSourceJobIdSkipsThePosting(String blank) {
        assertThat(NORMALIZER.normalize(withIdentity(blank, "greenhouse:figma", "1"))).isEmpty();
        assertThat(NORMALIZER.normalize(withIdentity("gh-figma-1", blank, "1"))).isEmpty();
        assertThat(NORMALIZER.normalize(withIdentity("gh-figma-1", "greenhouse:figma", blank))).isEmpty();
    }

    @Test
    void nulCharactersAreRemovedFromEveryTextFieldBecausePostgresTextCannotStoreThem() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting nul = new RawPosting("gh-\u0000figma-1", "greenhouse:figma", "1\u0000", "Fig\u0000ma",
                "Product\u0000 Designer", "Sea\u0000ttle, WA", "re\u0000mote", r.postedRaw(),
                "https://example.com/\u0000job", "plain\u0000 text", "<p>html\u0000</p>", null, null, null, null);
        Job job = normalized(nul);
        assertThat(job.id()).isEqualTo("gh-figma-1");
        assertThat(job.sourceJobId()).isEqualTo("1");
        assertThat(job.company()).isEqualTo("Figma");
        assertThat(job.title()).isEqualTo("Product Designer");
        assertThat(job.location()).isEqualTo("Seattle, WA");
        assertThat(job.workplace()).isEqualTo("remote");
        assertThat(job.url()).isEqualTo("https://example.com/job");
        assertThat(job.descriptionText()).isEqualTo("plain text");

        RawPosting html = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                r.location(), r.workplace(), r.postedRaw(), r.url(), null, "<p>a\u0000b</p>", null, null, null, null);
        assertThat(normalized(html).descriptionText()).isEqualTo("ab");
    }

    @Test
    void nullPostingIsSkipped() {
        assertThat(NORMALIZER.normalize(null)).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"http://example.com/job", "ftp://x", "javascript:alert(1)", "//example.com", " https://x"})
    void nonHttpsUrlBecomesEmptyStringAndTheJobIsKept(String url) {
        assertThat(normalized(withUrl(url)).url()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://example.com/job", "HTTPS://EXAMPLE.COM/JOB"})
    void httpsUrlIsKeptVerbatim(String url) {
        assertThat(normalized(withUrl(url)).url()).isEqualTo(url);
    }

    @Test
    void statedSalaryWinsOverSalaryInText() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting stated = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                r.location(), r.workplace(), r.postedRaw(), r.url(), null, "<p>$100,000 - $120,000</p>",
                Salary.of(150_000, 180_000, "USD", PayPeriod.YEAR), null, null, null);
        assertThat(normalized(stated).salary()).isEqualTo(Salary.of(150_000, 180_000, "USD", PayPeriod.YEAR));
    }

    private static RawPosting withStated(Salary stated, String html) {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        return new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(), r.location(),
                r.workplace(), r.postedRaw(), r.url(), null, html, stated, null, null, null);
    }

    static java.util.stream.Stream<Salary> invalidStatedSalaries() {
        java.math.BigDecimal ok = new java.math.BigDecimal("100000");
        return java.util.stream.Stream.of(
                new Salary(new java.math.BigDecimal("180000"), new java.math.BigDecimal("100000"), "USD", PayPeriod.YEAR),
                new Salary(ok, new java.math.BigDecimal("1000000000000000"), "USD", PayPeriod.YEAR),
                new Salary(new java.math.BigDecimal("-100000"), ok, "USD", PayPeriod.YEAR),
                new Salary(ok, ok, "ZZZ", PayPeriod.YEAR),
                new Salary(ok, ok, "usd", PayPeriod.YEAR),
                new Salary(ok, new java.math.BigDecimal("120000"), "USD", PayPeriod.HOUR));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("invalidStatedSalaries")
    void anInvalidStatedSalaryIsDroppedAndTheTextIsNotParsedInItsPlace(Salary bad) {
        Job job = normalized(withStated(bad, "<p>Other pay: $100,000 - $120,000</p>"));
        assertThat(job.salary()).isNull();
    }

    @Test
    void aValidStatedSalaryIsKept() {
        Salary good = Salary.of(45, 60, "USD", PayPeriod.HOUR);
        assertThat(normalized(withStated(good, "<p>x</p>")).salary()).isEqualTo(good);
    }

    @Test
    void salaryIsReadFromTheConvertedTextWhenNoneIsStated() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting text = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                r.location(), r.workplace(), r.postedRaw(), r.url(), null, "<p>Pay: $100,000 &ndash; $120,000</p>",
                null, null, null, null);
        Job job = normalized(text);
        assertThat(job.salary()).isEqualTo(Salary.of(100_000, 120_000, "USD", PayPeriod.YEAR));
        assertThat(job.sourceUpdatedAt()).isNull();
    }

    @Test
    void plainTextIsUsedVerbatimAndSkipsTheHtmlCleanup() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting plain = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                r.location(), r.workplace(), r.postedRaw(), r.url(), "a\n \n\n\nb  <c>", "<p>ignored</p>", null, null, null, null);
        assertThat(normalized(plain).descriptionText()).isEqualTo("a\n \n\n\nb  <c>");
    }

    @Test
    void emptyPlainTextFallsBackToTheHtml() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting empty = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                r.location(), r.workplace(), r.postedRaw(), r.url(), "", "<p>from html</p>", null, null, null, null);
        assertThat(normalized(empty).descriptionText()).isEqualTo("from html");
    }

    @Test
    void salaryInTextCarriesItsCurrencyAndPeriod() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting hourly = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                r.location(), r.workplace(), r.postedRaw(), r.url(), null, "<p>Pay $22.50 - $28.75 per hour</p>", null, null, null, null);
        Salary pay = normalized(hourly).salary();
        assertThat(pay.currency()).isEqualTo("USD");
        assertThat(pay.period()).isEqualTo(PayPeriod.HOUR);
        assertThat(pay.min()).isEqualByComparingTo("22.50");
    }

    @Test
    void aSalaryParserThatThrowsLeavesThePostingWithoutPay() {
        Normalizer failing = new Normalizer(Clock.fixed(NOW, ZoneOffset.UTC), (text, country) -> {
            throw new IllegalStateException("boom");
        });
        Optional<Job> job = failing.normalize(raw("2026-12-09T12:00:00+00:00"));
        assertThat(job).isPresent();
        assertThat(job.get().salary()).isNull();
    }

    private static RawPosting inCountry(String structuredCountry, String location, String html) {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        return new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(), location, r.workplace(),
                r.postedRaw(), r.url(), null, html, null, null, structuredCountry, null);
    }

    @Test
    void everyCountryTheLocationNamesIsKeptAndTheSingleCountryIsAlwaysAmongThem() {
        Job multi = normalized(inCountry(null, "Toronto, ON; Seattle, WA", "<p>x</p>"));
        assertThat(multi.country()).isNull();
        assertThat(multi.countries()).containsExactly("CA", "US");
        Job structured = normalized(inCountry("DE", "Seattle, WA", "<p>x</p>"));
        assertThat(structured.countries()).containsExactly("DE", "US");
        assertThat(normalized(inCountry(null, "Remote", "<p>x</p>")).countries()).isEmpty();
    }

    @Test
    void thePlacesAreKeptAndTheirCountriesAreTheJobsCountries() {
        Job multi = normalized(inCountry(null, "Toronto, ON; Seattle, WA", "<p>x</p>"));
        assertThat(multi.places()).containsExactly(
                new design.seekfolio.jobs.Place("CA", "Ontario", "Toronto"),
                new design.seekfolio.jobs.Place("US", "Washington", "Seattle"));
        Job structured = normalized(inCountry("DE", "Seattle, WA", "<p>x</p>"));
        assertThat(structured.places()).containsExactly(
                new design.seekfolio.jobs.Place("US", "Washington", "Seattle"),
                new design.seekfolio.jobs.Place("DE", null, null));
        assertThat(normalized(inCountry(null, "Remote", "<p>x</p>")).places()).isEmpty();
    }

    @Test
    void aStructuredCountryWinsOverTheLocationText() {
        assertThat(normalized(inCountry("CA", "Seattle, WA", "<p>x</p>")).country()).isEqualTo("CA");
    }

    @ParameterizedTest
    @ValueSource(strings = {"canada", "c", "", "  ", "CAN", "C1", "C\u0000A", "\u00c9\u00c9"})
    void aStructuredCountryThatIsNotTwoLettersIsAbsentAndTheLocationIsUsed(String bad) {
        assertThat(normalized(inCountry(bad, "Seattle, WA", "<p>x</p>")).country()).isEqualTo("US");
        assertThat(normalized(inCountry(bad, "Remote", "<p>x</p>")).country()).isNull();
    }

    @Test
    void twoLowerCaseLettersAreNormalisedAndUkBecomesGb() {
        assertThat(normalized(inCountry("ca", "Remote", "<p>x</p>")).country()).isEqualTo("CA");
        assertThat(normalized(inCountry(" au ", "Remote", "<p>x</p>")).country()).isEqualTo("AU");
        assertThat(normalized(inCountry("UK", "Remote", "<p>x</p>")).country()).isEqualTo("GB");
    }

    @Test
    void theCountryComesFromTheLocationWhenNoStructuredFieldExists() {
        assertThat(normalized(inCountry(null, "Toronto, ON", "<p>x</p>")).country()).isEqualTo("CA");
        assertThat(normalized(inCountry(null, "North America", "<p>x</p>")).country()).isNull();
    }

    @Test
    void aBareDollarInACanadianPostingIsCadAndAnExplicitCurrencyIsKept() {
        assertThat(normalized(inCountry(null, "Toronto, ON", "<p>Pay $120,000 - $150,000</p>")).salary())
                .isEqualTo(Salary.of(120_000, 150_000, "CAD", PayPeriod.YEAR));
        assertThat(normalized(inCountry("AU", "Sydney", "<p>Pay $120,000 - $150,000</p>")).salary())
                .isEqualTo(Salary.of(120_000, 150_000, "AUD", PayPeriod.YEAR));
        assertThat(normalized(inCountry("US", "Seattle, WA", "<p>Pay CAD $120,000 - $150,000</p>")).salary())
                .isEqualTo(Salary.of(120_000, 150_000, "CAD", PayPeriod.YEAR));
        assertThat(normalized(inCountry("GB", "London", "<p>Pay $120,000 - $150,000</p>")).salary())
                .isEqualTo(Salary.of(120_000, 150_000, "USD", PayPeriod.YEAR));
        assertThat(normalized(inCountry(null, "Remote", "<p>Pay $120,000 - $150,000</p>")).salary())
                .isEqualTo(Salary.of(120_000, 150_000, "USD", PayPeriod.YEAR));
    }

    @Test
    void noSalaryAnywhereIsNull() {
        assertThat(normalized(raw("2026-12-09T12:00:00+00:00")).salary()).isNull();
    }

    @Test
    void foreignOnlyFollowsTheLocation() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting london = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                "London, United Kingdom", r.workplace(), r.postedRaw(), r.url(), r.descriptionPlain(), r.descriptionHtml(), null, null, null, null);
        assertThat(normalized(london).foreignOnly()).isTrue();
        assertThat(normalized(r).foreignOnly()).isFalse();
    }

    @Test
    void aSourceHintThatTheJobIsAbroadMarksItForeignWhateverTheLocationSays() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting warsaw = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                "Warsaw; Poland", r.workplace(), r.postedRaw(), r.url(), r.descriptionPlain(), r.descriptionHtml(), null, null, null, null, true);
        RawPosting unhinted = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                "Warsaw; Poland", r.workplace(), r.postedRaw(), r.url(), r.descriptionPlain(), r.descriptionHtml(), null, null, null, null);
        assertThat(normalized(unhinted).foreignOnly()).as("the classifier alone does not flag Poland").isFalse();
        assertThat(normalized(warsaw).foreignOnly()).isTrue();
    }

    @Test
    void nullTextFieldsBecomeEmptyStringsAsInTheJsOutput() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting sparse = new RawPosting(r.id(), r.source(), r.sourceJobId(), null, r.title(), null, null,
                r.postedRaw(), r.url(), null, null, null, null, null, null);
        Job job = normalized(sparse);
        assertThat(job.company()).isEmpty();
        assertThat(job.location()).isEmpty();
        assertThat(job.workplace()).isEmpty();
        assertThat(job.descriptionText()).isEmpty();
        assertThat(job.foreignOnly()).isFalse();
    }
}
