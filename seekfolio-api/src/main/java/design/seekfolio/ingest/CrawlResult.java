package design.seekfolio.ingest;

import java.time.Instant;
import java.util.List;

/**
 * What one {@link CrawlService#crawlAll()} did.
 *
 * @param fetchedAt     when the crawl started
 * @param failedSources the boards ({@code "<provider>:<boardToken>"}) that could not be read or stored
 * @param jobsUpserted  jobs written across all boards
 * @param quality       one entry per board that was read, in crawl order
 */
public record CrawlResult(Instant fetchedAt, List<String> failedSources, int jobsUpserted,
        List<BoardQuality> quality) {

    public CrawlResult {
        failedSources = List.copyOf(failedSources);
        quality = List.copyOf(quality);
    }

    public CrawlResult(Instant fetchedAt, List<String> failedSources, int jobsUpserted) {
        this(fetchedAt, failedSources, jobsUpserted, List.of());
    }
}
