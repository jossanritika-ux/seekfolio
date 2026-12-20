package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import design.seekfolio.jobs.Job;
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
                null, "<p>Design things.</p>", null, Instant.parse("2026-12-18T08:00:00Z"));
    }

    private static RawPosting withUrl(String url) {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        return new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(), r.location(),
                r.workplace(), r.postedRaw(), url, r.descriptionPlain(), r.descriptionHtml(), r.statedSalary(), r.sourceUpdatedAt());
    }

    private static RawPosting withTitle(String title) {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        return new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), title, r.location(),
                r.workplace(), r.postedRaw(), r.url(), r.descriptionPlain(), r.descriptionHtml(), r.statedSalary(), r.sourceUpdatedAt());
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
                new Salary(150_000, 180_000, "USD"), null);
        assertThat(normalized(stated).salary()).isEqualTo(new Salary(150_000, 180_000, "USD"));
    }

    @Test
    void salaryIsReadFromTheConvertedTextWhenNoneIsStated() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting text = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                r.location(), r.workplace(), r.postedRaw(), r.url(), null, "<p>Pay: $100,000 &ndash; $120,000</p>",
                null, null);
        Job job = normalized(text);
        assertThat(job.salary()).isEqualTo(new Salary(100_000, 120_000, "USD"));
        assertThat(job.sourceUpdatedAt()).isNull();
    }

    @Test
    void plainTextIsUsedVerbatimAndSkipsTheHtmlCleanup() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting plain = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                r.location(), r.workplace(), r.postedRaw(), r.url(), "a\n \n\n\nb  <c>", "<p>ignored</p>", null, null);
        assertThat(normalized(plain).descriptionText()).isEqualTo("a\n \n\n\nb  <c>");
    }

    @Test
    void emptyPlainTextFallsBackToTheHtml() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting empty = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                r.location(), r.workplace(), r.postedRaw(), r.url(), "", "<p>from html</p>", null, null);
        assertThat(normalized(empty).descriptionText()).isEqualTo("from html");
    }

    @Test
    void noSalaryAnywhereIsNull() {
        assertThat(normalized(raw("2026-12-09T12:00:00+00:00")).salary()).isNull();
    }

    @Test
    void foreignOnlyFollowsTheLocation() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting london = new RawPosting(r.id(), r.source(), r.sourceJobId(), r.company(), r.title(),
                "London, United Kingdom", r.workplace(), r.postedRaw(), r.url(), r.descriptionPlain(), r.descriptionHtml(), null, null);
        assertThat(normalized(london).foreignOnly()).isTrue();
        assertThat(normalized(r).foreignOnly()).isFalse();
    }

    @Test
    void nullTextFieldsBecomeEmptyStringsAsInTheJsOutput() {
        RawPosting r = raw("2026-12-09T12:00:00+00:00");
        RawPosting sparse = new RawPosting(r.id(), r.source(), r.sourceJobId(), null, r.title(), null, null,
                r.postedRaw(), r.url(), null, null, null, null);
        Job job = normalized(sparse);
        assertThat(job.company()).isEmpty();
        assertThat(job.location()).isEmpty();
        assertThat(job.workplace()).isEmpty();
        assertThat(job.descriptionText()).isEmpty();
        assertThat(job.foreignOnly()).isFalse();
    }
}
