package design.seekfolio.jobs;

import java.time.Instant;
import java.util.List;

/**
 * Remembers when each board last crawled successfully, a few crawls deep. The closure sweep
 * reads it to know what "absent from the last three successful crawls of this board" means.
 */
public interface CrawlSuccessRepository {

    /**
     * Records one successful crawl of one board and forgets all but the latest {@code keep} of
     * that board. Recording the same instant twice is harmless.
     *
     * @param source one board, {@code "<provider>:<boardToken>"}
     */
    void record(String source, Instant crawledAt, int keep);

    /** Start times of the latest {@code limit} successful crawls of the board, newest first. */
    List<Instant> latest(String source, int limit);
}
