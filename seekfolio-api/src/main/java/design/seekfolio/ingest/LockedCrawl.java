package design.seekfolio.ingest;

import java.util.Optional;

import design.seekfolio.jobs.CrawlLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The one way a whole crawl is started: {@link CrawlService#crawlAll()} under the {@link CrawlLock}.
 * The in-app {@link CrawlScheduler} and the one-shot {@link CrawlRunner} both come through here, so
 * a crawl started by one never overlaps a crawl started by the other. The retention purge
 * ({@link RetentionService}) runs at the end of each crawl, inside the same lock.
 */
@Service
public class LockedCrawl {

    private static final Logger LOG = LoggerFactory.getLogger(LockedCrawl.class);

    private final CrawlService crawl;
    private final CrawlLock lock;
    private final RetentionService retention;

    public LockedCrawl(CrawlService crawl, CrawlLock lock, RetentionService retention) {
        this.crawl = crawl;
        this.lock = lock;
        this.retention = retention;
    }

    /** The crawl, then the retention purge, both inside the lock. */
    private CrawlResult crawlThenPurge() {
        CrawlResult result = crawl.crawlAll();
        retention.purgeExpired();
        return result;
    }

    /**
     * Crawls every board, then deletes the postings closed longer than the retention allows, unless a
     * crawl is already running.
     *
     * @return the result, or empty when another crawl holds the lock and nothing was crawled
     */
    public Optional<CrawlResult> crawlIfIdle() {
        Optional<CrawlResult> result = lock.runExclusively(this::crawlThenPurge);
        if (result.isEmpty()) {
            LOG.info("crawl already running");
        } else {
            LOG.info("crawl finished: jobsUpserted={} failedSources={}", result.get().jobsUpserted(),
                    result.get().failedSources());
        }
        return result;
    }
}
