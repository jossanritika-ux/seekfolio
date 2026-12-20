package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import design.seekfolio.jobs.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Deletes postings that have been closed for longer than {@code seekfolio.ingest.retention.closed-days}
 * (60 by default; 0 keeps them for ever), together with their raw payloads. Open postings are never
 * touched. {@link LockedCrawl} calls it at the end of each crawl, inside the crawl lock, so it never
 * runs in serve mode. Logging: the number deleted, nothing else.
 */
@Service
public class RetentionService {

    private static final Logger LOG = LoggerFactory.getLogger(RetentionService.class);

    /** Postings per DELETE statement. */
    static final int BATCH_SIZE = 500;

    private final JobRepository jobs;
    private final Clock clock;
    private final int closedDays;

    public RetentionService(IngestProperties properties, JobRepository jobs, Clock clock) {
        this.jobs = jobs;
        this.clock = clock;
        this.closedDays = properties.retention().closedDays();
    }

    /**
     * Deletes the expired postings. A failure is logged by class only and never fails the crawl that
     * has just finished: the next crawl tries again.
     *
     * @return how many postings were deleted
     */
    public int purgeExpired() {
        if (closedDays == 0) {
            return 0;
        }
        try {
            Instant cutoff = clock.instant().minus(Duration.ofDays(closedDays));
            int deleted = jobs.deleteClosedBefore(cutoff, BATCH_SIZE);
            LOG.info("retention deleted {} closed postings", deleted);
            return deleted;
        } catch (RuntimeException e) {
            LOG.error("retention failed: {}", e.getClass().getSimpleName());
            return 0;
        }
    }
}
