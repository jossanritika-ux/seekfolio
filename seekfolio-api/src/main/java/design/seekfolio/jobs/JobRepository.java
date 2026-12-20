package design.seekfolio.jobs;

import java.time.Instant;
import java.util.List;

/**
 * Persistence for {@link Job}, keyed on the natural key
 * {@code (source, source_job_id)}.
 *
 * <p>Spec §5.3: dedupe is within a source only. In this slice every company
 * appears on exactly one board, so the natural key is sufficient and
 * cross-source duplicates cannot occur. Normalized
 * {@code (company, title, location)} matching becomes necessary when aggregator
 * feeds introduce overlap, and is deliberately not implemented here.
 */
public interface JobRepository {

    /**
     * Inserts new postings and updates changed ones, matching on
     * {@code (source, source_job_id)}. A posting whose {@code contentHash} is
     * unchanged is a no-op apart from its {@code last_seen_at} stamp.
     */
    void upsertAll(List<Job> jobs);

    /** Every posting that has not been closed. */
    List<Job> findAllOpen();

    /**
     * Closes postings from {@code source} that the crawl has not seen since
     * {@code cutoff} — a posting that has vanished from its board is gone.
     */
    void closeNotSeenSince(String source, Instant cutoff);
}
