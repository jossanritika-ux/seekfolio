package design.seekfolio.jobs;

import java.time.Instant;
import java.util.List;

/**
 * How the last crawl went, as the site shows it.
 *
 * @param fetchedAt     when the crawl started
 * @param failedSources the boards ({@code "<provider>:<boardToken>"}) that could not be read in it
 */
public record CrawlStatus(Instant fetchedAt, List<String> failedSources) {

    public CrawlStatus {
        failedSources = List.copyOf(failedSources);
    }
}
