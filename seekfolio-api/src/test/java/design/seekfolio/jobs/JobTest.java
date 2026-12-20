package design.seekfolio.jobs;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec §5.2: {@code content_hash} is what lets a crawl skip no-op writes, so the
 * two properties that matter are both pinned here — equal content hashes equal,
 * and changed content hashes differently. The exclusion of {@code lastSeenAt} is
 * the whole point: every crawl re-sees every open posting, and if the timestamp
 * fed the hash, every crawl would rewrite every row.
 */
class JobTest {

    private static final Instant POSTED = Instant.parse("2026-12-01T09:00:00Z");
    private static final Instant FIRST_SEEN = Instant.parse("2026-12-01T09:05:00Z");

    private static Job job(String descriptionText, Salary salary, Instant lastSeenAt) {
        return Job.of(
                "gh-figma-4512003",
                "greenhouse",
                "4512003",
                "Figma",
                "Senior Backend Engineer",
                "San Francisco, CA",
                "hybrid",
                false,
                POSTED,
                PostedPrecision.TIMESTAMP,
                "https://boards.greenhouse.io/figma/jobs/4512003",
                descriptionText,
                salary,
                FIRST_SEEN,
                lastSeenAt,
                null);
    }

    @Test
    void contentHashIsStableAcrossEqualContent() {
        Job first = job("Build the thing.", new Salary(180_000, 220_000, "USD"), FIRST_SEEN);
        Job second = job("Build the thing.", new Salary(180_000, 220_000, "USD"), FIRST_SEEN);

        assertThat(first.contentHash()).isEqualTo(second.contentHash());
    }

    @Test
    void contentHashIgnoresLastSeenAt() {
        Job crawledOnce = job("Build the thing.", null, FIRST_SEEN);
        Job crawledAgainADayLater = job("Build the thing.", null, FIRST_SEEN.plusSeconds(86_400));

        assertThat(crawledAgainADayLater.contentHash())
                .as("re-seeing an unchanged posting must be a no-op write")
                .isEqualTo(crawledOnce.contentHash());
    }

    @Test
    void contentHashChangesWhenDescriptionChanges() {
        Job before = job("Build the thing.", null, FIRST_SEEN);
        Job after = job("Build the thing. Now with on-call.", null, FIRST_SEEN);

        assertThat(after.contentHash()).isNotEqualTo(before.contentHash());
    }

    @Test
    void contentHashChangesWhenSalaryChanges() {
        Job unpaid = job("Build the thing.", null, FIRST_SEEN);
        Job paid = job("Build the thing.", new Salary(180_000, 220_000, "USD"), FIRST_SEEN);

        assertThat(paid.contentHash()).isNotEqualTo(unpaid.contentHash());
    }

    @Test
    void contentHashIsNotAmbiguousAcrossFieldBoundaries() {
        Job splitOneWay = Job.of("id", "greenhouse", "1", "Acme", "Staff Engineer", "Remote",
                "remote", false, POSTED, PostedPrecision.DATE, "", "d", null, FIRST_SEEN, FIRST_SEEN, null);
        Job splitAnother = Job.of("id", "greenhouse", "1", "Acme Staff", "Engineer", "Remote",
                "remote", false, POSTED, PostedPrecision.DATE, "", "d", null, FIRST_SEEN, FIRST_SEEN, null);

        assertThat(splitAnother.contentHash())
                .as("field boundaries must survive concatenation")
                .isNotEqualTo(splitOneWay.contentHash());
    }

    @Test
    void salaryIsNullWhenNotStated() {
        Job job = job("Build the thing.", null, FIRST_SEEN);

        assertThat(job.salary()).isNull();
        assertThat(job.contentHash()).isNotBlank();
    }
}
