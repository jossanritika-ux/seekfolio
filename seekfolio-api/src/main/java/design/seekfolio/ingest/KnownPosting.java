package design.seekfolio.ingest;

import java.time.Instant;

/**
 * What the store already has for one posting.
 *
 * @param sourceUpdatedAt the source's last-modified stamp saved with it, or {@code null}
 */
public record KnownPosting(Instant sourceUpdatedAt) {
}
