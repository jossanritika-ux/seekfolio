package design.seekfolio.ingest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Crawl-worker mode ({@code seekfolio.mode=crawl-worker}): no web server, and the process stays up, looking
 * at the request queue a fixed delay after the last look ended, so one request runs at a time. It exists only
 * in that mode; in serve mode and in one-shot crawl mode nothing here is created.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "seekfolio.mode", havingValue = "crawl-worker")
public class CrawlWorkerRunner {

    private static final Logger LOG = LoggerFactory.getLogger(CrawlWorkerRunner.class);

    private final CrawlRequestWorker worker;

    public CrawlWorkerRunner(CrawlRequestWorker worker) {
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${seekfolio.crawl.emergency.poll-interval:PT5S}",
            initialDelayString = "${seekfolio.crawl.emergency.poll-initial-delay:PT1S}")
    void poll() {
        try {
            while (worker.runNext()) {
                // Drain what is waiting before sleeping again.
            }
        } catch (RuntimeException e) {
            LOG.error("crawl worker poll failed: {}", e.getClass().getSimpleName());
        }
    }
}
