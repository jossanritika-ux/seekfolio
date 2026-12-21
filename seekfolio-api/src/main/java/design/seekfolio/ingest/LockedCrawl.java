package design.seekfolio.ingest;

import java.time.Clock;
import java.util.Optional;

import design.seekfolio.jobs.CrawlLock;
import design.seekfolio.shared.CrawlCompleted;
import design.seekfolio.shared.CrawlEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The one way a whole crawl is started: {@link CrawlService#crawlAll()} under the {@link CrawlLock}.
 * The in-app {@link CrawlScheduler} and the one-shot {@link CrawlRunner} both come through here, so
 * a crawl started by one never overlaps a crawl started by the other. The retention purge
 * ({@link RetentionService}) runs at the end of each crawl, inside the same lock, and then the crawl
 * tells the application it has ended ({@link CrawlCompleted} through {@link CrawlEvents}), so what
 * listens (alert emails) never runs beside a crawl and sees the store as the crawl left it.
 */
@Service
public class LockedCrawl {

    private static final Logger LOG = LoggerFactory.getLogger(LockedCrawl.class);

    private final CrawlService crawl;
    private final CrawlLock lock;
    private final RetentionService retention;
    private final CrawlEvents events;
    private final Clock clock;

    public LockedCrawl(CrawlService crawl, CrawlLock lock, RetentionService retention, CrawlEvents events, Clock clock) {
        this.crawl = crawl;
        this.lock = lock;
        this.retention = retention;
        this.events = events;
        this.clock = clock;
    }

    /** The crawl, then the retention purge, then the event, all inside the lock. */
    private CrawlResult crawlThenPurge() {
        CrawlResult result = crawl.crawlAll();
        retention.purgeExpired();
        publish(result);
        return result;
    }

    /**
     * A crawl that stored something, or had nothing fail, is one whose postings can be trusted. A listener's
     * failure never reaches the crawl: it is over, and its result stands.
     */
    private void publish(CrawlResult result) {
        boolean succeeded = result.failedSources().isEmpty() || result.jobsUpserted() > 0;
        try {
            events.publish(new CrawlCompleted(clock.instant(), succeeded));
        } catch (RuntimeException e) {
            // The class only: a listener's message may carry user data.
            LOG.warn("crawl-completed event not delivered ({})", e.getClass().getSimpleName());
        }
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
