package design.seekfolio.shared;

import java.time.Instant;

/**
 * A crawl ended: the moment it finished and whether it stored anything it could trust. Carries no
 * posting data; listeners read the store themselves.
 */
public record CrawlCompleted(Instant finishedAt, boolean succeeded) {
}
