package design.seekfolio.jobs;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Keeps what a source sent for each posting, so a better parser can re-read it later without
 * asking the source again. One row per posting, replaced on every read.
 *
 * <p>The stored JSON is <strong>semantically identical</strong> to what was received, not
 * byte-identical: PostgreSQL's {@code jsonb} drops insignificant whitespace, keeps one value for a
 * repeated key and may reorder keys. Nothing here ever reaches a {@link Job}, a log line or an
 * exception message.
 */
public interface JobRawStore {

    /**
     * One posting's payload.
     *
     * @param source      the board, {@code "<provider>:<boardToken>"}
     * @param sourceJobId the posting's id on that board; the row it belongs to must already exist
     * @param payload     the JSON text the adapter kept; an empty one is ignored, and so is one
     *                    holding a {@code \u0000} escape, which {@code jsonb} cannot store
     */
    record Entry(String source, String sourceJobId, String payload) {
    }

    /**
     * Stores or replaces the payloads, all stamped {@code fetchedAt}. An entry with no matching
     * posting is ignored. The batch is atomic; failure throws a {@link JobPersistenceException}
     * whose message never contains payload content.
     */
    void upsertAll(List<Entry> entries, Instant fetchedAt);

    /**
     * The postings of one board that should be read again: those with no stored payload and those
     * whose payload was fetched before {@code fetchedBefore}.
     *
     * @return {@code source_job_id}s
     */
    Set<String> findStale(String source, Instant fetchedBefore);
}
