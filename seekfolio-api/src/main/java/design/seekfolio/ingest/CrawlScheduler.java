package design.seekfolio.ingest;

import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs a crawl on a timer. It exists only when {@code seekfolio.ingest.schedule.enabled=true} and
 * the application is not in crawl, crawl-worker or rederive mode; by default no timer is created, so tests and local runs
 * never reach the network. The intended production use is an external scheduler running crawl mode
 * ({@link CrawlRunner}), not this timer. The next crawl starts one {@code interval} after the last
 * one ended, and a run that is somehow still going, here or in another process, makes the next
 * one skip rather than overlap ({@link LockedCrawl}).
 */
@Component
@EnableScheduling
@ConditionalOnExpression(
        "'${seekfolio.ingest.schedule.enabled:false}' == 'true' and '${seekfolio.mode:serve}' != 'crawl' and '${seekfolio.mode:serve}' != 'rederive' and '${seekfolio.mode:serve}' != 'crawl-worker'")
public class CrawlScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(CrawlScheduler.class);

    private final LockedCrawl crawl;
    private final AtomicBoolean running = new AtomicBoolean();

    public CrawlScheduler(LockedCrawl crawl) {
        this.crawl = crawl;
    }

    @Scheduled(fixedDelayString = "${seekfolio.ingest.schedule.interval:PT6H}",
            initialDelayString = "${seekfolio.ingest.schedule.initial-delay:PT1M}")
    public void run() {
        if (!running.compareAndSet(false, true)) {
            LOG.warn("previous crawl still running; skipping this one");
            return;
        }
        try {
            crawl.crawlIfIdle();
        } catch (RuntimeException e) {
            // The class only: a message may carry source content.
            LOG.error("crawl failed: {}", e.getClass().getSimpleName());
        } finally {
            running.set(false);
        }
    }
}
