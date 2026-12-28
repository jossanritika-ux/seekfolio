package design.seekfolio.jobs;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Persistence for {@link Job}, keyed on the natural key
 * {@code (source, source_job_id)}.
 *
 * <p><strong>{@code source} is one board, not one provider.</strong> It is
 * formatted {@code "<provider>:<boardToken>"} — {@code "greenhouse:lyft"}, not
 * {@code "greenhouse"}. The granularity is load-bearing rather than cosmetic:
 * {@link #closeNotSeenSince} is called once per board that crawled successfully,
 * so a provider-level key would let one failing board close every posting from
 * every company on that provider. Spec §6 requires the opposite — stale beats
 * absent.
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
     * {@code (source, source_job_id)}. The batch is atomic: if any row is
     * rejected no row of it is stored, and a {@link JobPersistenceException} is
     * thrown whose message never contains posting content.
     *
     * <p>The no-op-write optimization applies to the <strong>content columns
     * only</strong>: when a posting's {@link Job#contentHash()} matches the
     * stored one, the content columns are left untouched. The lifecycle columns
     * are always maintained, whether or not the content changed:
     *
     * <ul>
     *   <li>{@code last_seen_at} is advanced to this sighting and never moves
     *       backwards: an older sighting (a retried or overlapping crawl) does not
     *       lower it, because that could push a live posting under the next
     *       sweep's cutoff.</li>
     *   <li>{@code closed_at} is always cleared back to {@code null}. A sighting
     *       means the posting is on its board, so it is open by definition.</li>
     * </ul>
     *
     * <p>An insert is a sighting too, so a new row is always stored open: a
     * {@link Job#closedAt()} carried on an inserted posting is ignored.
     *
     * <p>Clearing {@code closed_at} is not optional. Boards transiently drop and
     * restore postings, and the sweep closes anything missed for long enough. A
     * restored posting returns with identical content, so without this it would
     * stay closed permanently and vanish from {@link #findAllOpen} for good —
     * silent loss of a real, open job that no later crawl could heal.
     */
    void upsertAll(List<Job> jobs);

    /**
     * Records that postings of one board were seen without being read: the source's stamp said
     * nothing had changed, or the read failed and will be retried. Same lifecycle effect as an
     * upsert sighting, no content touched: {@code last_seen_at} advances to {@code seenAt} and
     * never moves backwards, and {@code closed_at} is cleared. Ids the store does not hold are
     * ignored; nothing is inserted.
     *
     * @param source one board, {@code "<provider>:<boardToken>"}
     */
    void markSeen(String source, Collection<String> sourceJobIds, Instant seenAt);

    /**
     * What the store holds for one board, open or closed: each posting's {@code source_job_id}
     * mapped to its {@code source_updated_at}, which is {@code null} for a posting whose source
     * gives no such stamp. Used to skip detail fetches that cannot have changed anything.
     */
    Map<String, Instant> findSourceUpdatedAt(String source);

    /** Every posting that has not been closed. */
    List<Job> findAllOpen();

    /**
     * Hands the open postings whose lower-cased title contains one of {@code titleWords} (already lower-cased) to
     * {@code visitor}, newest first, until it returns {@code false}. Their text is left out ({@code descriptionText}
     * is empty), so a caller that reads only titles and places costs a few short rows, not every description. No
     * word, no posting.
     */
    default void visitOpenTitled(List<String> titleWords, Predicate<Job> visitor) {
        for (Job job : findAllOpen()) {
            String title = job.title() == null ? "" : job.title().toLowerCase(Locale.ROOT);
            if (titleWords.stream().anyMatch(title::contains) && !visitor.test(job)) {
                return;
            }
        }
    }

    /**
     * The open postings first seen strictly after {@code since}, newest first (by {@code first_seen_at},
     * then id). What an alert run reads: a posting that closes, or is restored, is not "new" again.
     */
    List<Job> openJobsFirstSeenAfter(Instant since);

    /**
     * The description text of one open posting, by its {@code id}; empty for an unknown or closed one.
     * The list the API serves leaves the text out, so the job page reads it here.
     */
    Optional<String> findOpenText(String id);

    /** How many postings of one board are open ({@code closed_at IS NULL}). */
    int countOpen(String source);

    /**
     * Closes postings from one board that the crawl has not seen since
     * {@code cutoff} — a posting that has vanished from its board is gone.
     *
     * @param source one board, {@code "<provider>:<boardToken>"} as above, e.g.
     *               {@code "greenhouse:lyft"}. Call this <strong>only</strong> for
     *               a board whose crawl actually succeeded: a board that errored
     *               saw none of its postings, and closing on that basis would
     *               delete a healthy company's whole listing.
     * @param cutoff postings whose {@code last_seen_at} is older than this are
     *               closed. Only rows that are still open ({@code closed_at IS
     *               NULL}) are affected, so an already-closed posting keeps its
     *               original closure time instead of having it re-stamped by
     *               every later sweep.
     */
    void closeNotSeenSince(String source, Instant cutoff);

    /**
     * Deletes postings closed before {@code cutoff}, with their raw payloads ({@code job_raw} rows go
     * with the posting), {@code batchSize} postings per statement. An open posting
     * ({@code closed_at IS NULL}) is never deleted, whatever its age.
     *
     * @return how many postings were deleted
     */
    int deleteClosedBefore(Instant cutoff, int batchSize);
}
