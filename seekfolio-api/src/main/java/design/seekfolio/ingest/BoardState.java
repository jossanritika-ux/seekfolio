package design.seekfolio.ingest;

import java.time.Instant;

/**
 * A board with what the registry knows about when it was last read and wanted; what {@link BoardScheduler}
 * decides from.
 *
 * @param status          {@code NEW} or {@code ACTIVE} (only those two are ever crawled)
 * @param tier            the stored tier, {@code HOT}, {@code WARM} or {@code COLD}
 * @param lastCrawledAt   the last attempt, successful or not; {@code null} when never read
 * @param lastDemandedAt  when a user last needed this board; {@code null} when never
 */
public record BoardState(Board board, String status, String tier, Instant lastCrawledAt, Instant lastDemandedAt) {
}
