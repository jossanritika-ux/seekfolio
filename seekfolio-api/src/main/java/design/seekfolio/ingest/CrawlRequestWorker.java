package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import design.seekfolio.shared.CrawlRequests.State;
import design.seekfolio.shared.EmergencyFetch;
import design.seekfolio.shared.EmergencyFetch.FetchPlan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Takes one queued crawl request at a time and runs its emergency fetch. It exists only in crawl-worker mode
 * ({@code seekfolio.mode=crawl-worker}); the serving API never has one, so it can never fetch a board.
 *
 * <p>A request is planned for at most {@code max-boards} boards, fewer when the hour's budget
 * ({@code per-hour-boards}, boards fetched by every request, skipped ones not counted) has little left; with
 * none left the request stays queued for a later look. Each board's outcome is stored as it happens, so the
 * status endpoint shows progress. A board that fails or is skipped does not fail the request; only a fault of
 * the fetch itself does ({@code FAILED}). A request left {@code RUNNING} by a worker that died is failed once it
 * is older than {@code stale-after}, which frees the user's one open slot. Logs hold counts only.
 */
@Service
@ConditionalOnProperty(name = "seekfolio.mode", havingValue = "crawl-worker")
public class CrawlRequestWorker {

    private static final Logger LOG = LoggerFactory.getLogger(CrawlRequestWorker.class);

    private final JdbcCrawlRequests queue;
    private final EmergencyFetch fetcher;
    private final EmergencyProperties properties;
    private final Clock clock;

    public CrawlRequestWorker(JdbcCrawlRequests queue, EmergencyFetch fetcher, EmergencyProperties properties,
            Clock clock) {
        this.queue = queue;
        this.fetcher = fetcher;
        this.properties = properties;
        this.clock = clock;
    }

    /** Works on the oldest queued request, if any and if the hour's budget allows. Returns whether it ran one. */
    public boolean runNext() {
        if (!properties.enabled()) {
            return false;
        }
        Instant now = clock.instant();
        int stale = queue.failStale(now.minus(properties.staleAfter()), now);
        if (stale > 0) {
            LOG.warn("crawl requests failed as left running: {}", stale);
        }
        int budget = properties.perHourBoards() - queue.boardsFetchedSince(now.minus(Duration.ofHours(1)));
        if (budget <= 0) {
            LOG.info("crawl request waits: the hour's board budget is used up");
            return false;
        }
        Optional<JdbcCrawlRequests.Claimed> claimed = queue.claimNext(now);
        if (claimed.isEmpty()) {
            return false;
        }
        run(claimed.get(), Math.min(properties.maxBoards(), budget));
        return true;
    }

    private void run(JdbcCrawlRequests.Claimed request, int maxBoards) {
        try {
            FetchPlan plan = fetcher.plan(request.demand().titles(), request.demand().places(), maxBoards);
            queue.planned(request.id(), plan.boards().size());
            fetcher.run(plan, outcome -> queue.boardDone(request.id(), outcome, clock.instant()));
            queue.finish(request.id(), State.DONE, clock.instant());
            LOG.info("crawl request done: boards={}", plan.boards().size());
        } catch (RuntimeException e) {
            // The class only: a message may carry source content.
            LOG.error("crawl request failed: {}", e.getClass().getSimpleName());
            queue.finish(request.id(), State.FAILED, clock.instant());
        }
    }
}
