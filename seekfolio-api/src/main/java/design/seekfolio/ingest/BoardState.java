package design.seekfolio.ingest;

import java.time.Instant;
import java.util.Set;

/**
 * A board with what the registry knows about when it was last read and wanted; what {@link BoardScheduler}
 * decides from.
 *
 * @param status          {@code NEW} or {@code ACTIVE} (only those two are ever crawled)
 * @param tier            the stored tier, {@code HOT}, {@code WARM} or {@code COLD}
 * @param lastCrawledAt   the last attempt, successful or not; {@code null} when never read
 * @param lastDemandedAt  when a user last needed this board; {@code null} when never
 * @param openJobs        open postings at the last successful crawl; {@code null} when never read
 * @param countries       the countries its postings named, learned from past crawls
 * @param families        the job families its postings fit, learned from past crawls
 */
public record BoardState(Board board, String status, String tier, Instant lastCrawledAt, Instant lastDemandedAt,
        Integer openJobs, Set<String> countries, Set<String> families) {

    public BoardState {
        countries = countries == null ? Set.of() : Set.copyOf(countries);
        families = families == null ? Set.of() : Set.copyOf(families);
    }

    /** A board with no learned history. */
    public BoardState(Board board, String status, String tier, Instant lastCrawledAt, Instant lastDemandedAt) {
        this(board, status, tier, lastCrawledAt, lastDemandedAt, null, Set.of(), Set.of());
    }
}
