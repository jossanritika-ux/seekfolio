package design.seekfolio.ingest;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Crawl mode ({@code seekfolio.mode=crawl}): one crawl at start-up, then the application ends, for an
 * external scheduler (cron, launchd, a scheduled container) to run. It exists only in that mode; in
 * the default {@code serve} mode nothing here is created.
 *
 * <p>Boards that failed are normal and already recorded in {@code crawl_status}, so a crawl that
 * finished, or that was skipped because another was running, ends the process with exit code 0.
 * Only a crawl that could not run at all (the database is unreachable) throws, and that leaves the
 * process with a non-zero exit code; see {@code SeekfolioApiApplication}.
 */
@Component
@ConditionalOnProperty(name = "seekfolio.mode", havingValue = "crawl")
public class CrawlRunner implements ApplicationRunner {

    private final LockedCrawl crawl;

    public CrawlRunner(LockedCrawl crawl) {
        this.crawl = crawl;
    }

    @Override
    public void run(ApplicationArguments args) {
        crawl.crawlIfIdle();
    }
}
