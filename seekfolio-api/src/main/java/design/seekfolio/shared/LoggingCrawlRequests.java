package design.seekfolio.shared;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The stand-in {@link CrawlRequests} for when {@code ingest} provides none: it keeps the latest request of
 * each user in memory (so a repeat is seen) and counts them, and logs a count only, never a title or a
 * place. Nothing is crawled. Replaced by the queue-backed one in {@code ingest}; see
 * {@link CrawlRequestsConfiguration}.
 */
public class LoggingCrawlRequests implements CrawlRequests {

    private static final Logger LOG = LoggerFactory.getLogger(LoggingCrawlRequests.class);

    private final AtomicInteger enqueued = new AtomicInteger();
    private final Map<UUID, Status> latest = new ConcurrentHashMap<>();

    @Override
    public void enqueue(UUID userId, Demand demand) {
        latest.put(userId, new Status(demand.fingerprint(), State.QUEUED));
        LOG.info("crawl request recorded, nothing will be crawled: total={}", enqueued.incrementAndGet());
    }

    @Override
    public Optional<Status> statusOf(UUID userId) {
        return Optional.ofNullable(latest.get(userId));
    }

    /** How many requests were enqueued since start. */
    public int enqueuedCount() {
        return enqueued.get();
    }
}
