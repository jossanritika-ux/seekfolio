package design.seekfolio.ingest;

import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs {@link CrawlService#crawlAll()} on a timer. It exists only when
 * {@code seekfolio.ingest.schedule.enabled=true}; by default no timer is created, so tests and
 * local runs never reach the network. The next crawl starts one {@code interval} after the last
 * one ended, and a run that is somehow still going makes the next one skip rather than overlap.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "seekfolio.ingest.schedule.enabled", havingValue = "true")
public class CrawlScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(CrawlScheduler.class);

    private final CrawlService crawl;
    private final AtomicBoolean running = new AtomicBoolean();

    public CrawlScheduler(CrawlService crawl) {
        this.crawl = crawl;
    }

    @Scheduled(fixedDelayString = "${seekfolio.ingest.schedule.interval:PT30M}",
            initialDelayString = "${seekfolio.ingest.schedule.initial-delay:PT1M}")
    public void run() {
        if (!running.compareAndSet(false, true)) {
            LOG.warn("previous crawl still running; skipping this one");
            return;
        }
        try {
            CrawlResult result = crawl.crawlAll();
            LOG.info("crawl finished: jobsUpserted={} failedSources={}", result.jobsUpserted(),
                    result.failedSources());
        } catch (RuntimeException e) {
            // The class only: a message may carry source content.
            LOG.error("crawl failed: {}", e.getClass().getSimpleName());
        } finally {
            running.set(false);
        }
    }
}
