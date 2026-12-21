package design.seekfolio.ingest;

import design.seekfolio.jobs.CrawlLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Re-derive mode ({@code seekfolio.mode=rederive}, {@code make rederive-places REDERIVE=yes}): one pass of
 * {@link PlacesRederiver} over the stored postings, then the application ends. No web server, no timer, no
 * request to any board. It takes the crawl lock so it never overlaps a crawl, and logs only counts.
 */
@Component
@ConditionalOnProperty(name = "seekfolio.mode", havingValue = "rederive")
public class RederiveRunner implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(RederiveRunner.class);

    private final PlacesRederiver rederiver;
    private final CrawlLock lock;
    private volatile PlacesRederiver.Result result;

    public RederiveRunner(PlacesRederiver rederiver, CrawlLock lock) {
        this.rederiver = rederiver;
        this.lock = lock;
    }

    @Override
    public void run(ApplicationArguments args) {
        var done = lock.runExclusively(rederiver::run);
        if (done.isEmpty()) {
            LOG.info("rederive skipped: a crawl is running");
        } else {
            result = done.get();
            LOG.info("rederive finished: updated={} unchanged={} unparsable={}", result.updated(),
                    result.unchanged(), result.unparsable());
        }
    }

    /** What the run did, or {@code null} when it was skipped; for tests. */
    public PlacesRederiver.Result result() {
        return result;
    }
}
