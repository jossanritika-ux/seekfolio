package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import design.seekfolio.jobs.CrawlLock;
import design.seekfolio.shared.CrawlCompleted;
import design.seekfolio.shared.CrawlEvents;
import design.seekfolio.shared.InMemoryCrawlEvents;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The crawl tells the application it has ended: once per run, after the purge, only when a crawl ran. */
class LockedCrawlEventTest {

    private static final Instant FINISHED = Instant.parse("2026-12-20T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(FINISHED, ZoneOffset.UTC);

    private static final CrawlLock FREE = new CrawlLock() {
        @Override
        public <T> Optional<T> runExclusively(Supplier<T> work) {
            return Optional.ofNullable(work.get());
        }
    };

    private static final CrawlLock HELD = new CrawlLock() {
        @Override
        public <T> Optional<T> runExclusively(Supplier<T> work) {
            return Optional.empty();
        }
    };

    private final List<String> order = new ArrayList<>();
    private final List<CrawlCompleted> events = new ArrayList<>();

    private CrawlService crawlReturning(CrawlResult result) {
        CrawlService service = mock(CrawlService.class);
        when(service.crawlAll()).thenAnswer(i -> {
            order.add("crawl");
            return result;
        });
        return service;
    }

    private RetentionService purge() {
        RetentionService retention = mock(RetentionService.class);
        when(retention.purgeExpired()).thenAnswer(i -> {
            order.add("purge");
            return 0;
        });
        return retention;
    }

    private CrawlEvents recording() {
        InMemoryCrawlEvents bus = new InMemoryCrawlEvents();
        bus.onCompleted(event -> {
            order.add("event");
            events.add(event);
        });
        return bus;
    }

    @Test
    void publishesOnceAfterTheRetentionPurgeWithTheMomentTheCrawlEnded() {
        LockedCrawl crawl = new LockedCrawl(crawlReturning(new CrawlResult(Instant.EPOCH, List.of(), 3)), FREE, purge(),
                recording(), CLOCK);

        crawl.crawlIfIdle();

        assertThat(order).containsExactly("crawl", "purge", "event");
        assertThat(events).containsExactly(new CrawlCompleted(FINISHED, true));
    }

    @Test
    void aCrawlThatReadNothingAndFailedEverywhereIsPublishedAsNotSucceeded() {
        LockedCrawl crawl = new LockedCrawl(crawlReturning(new CrawlResult(Instant.EPOCH, List.of("lever:x"), 0)), FREE,
                purge(), recording(), CLOCK);

        crawl.crawlIfIdle();

        assertThat(events).containsExactly(new CrawlCompleted(FINISHED, false));
    }

    @Test
    void aCrawlWithSomeFailedBoardsButStoredPostingsIsPublishedAsSucceeded() {
        LockedCrawl crawl = new LockedCrawl(crawlReturning(new CrawlResult(Instant.EPOCH, List.of("lever:x"), 2)), FREE,
                purge(), recording(), CLOCK);

        crawl.crawlIfIdle();

        assertThat(events).containsExactly(new CrawlCompleted(FINISHED, true));
    }

    @Test
    void publishesNothingWhenAnotherCrawlHoldsTheLockSoNothingWasCrawled() {
        LockedCrawl crawl = new LockedCrawl(crawlReturning(new CrawlResult(Instant.EPOCH, List.of(), 3)), HELD, purge(),
                recording(), CLOCK);

        crawl.crawlIfIdle();

        assertThat(order).isEmpty();
        assertThat(events).isEmpty();
    }

    @Test
    void publishesNothingWhenTheCrawlOrThePurgeFails() {
        CrawlService failing = mock(CrawlService.class);
        when(failing.crawlAll()).thenThrow(new IllegalStateException("db down"));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> new LockedCrawl(failing, FREE, purge(), recording(), CLOCK).crawlIfIdle())
                .isInstanceOf(IllegalStateException.class);

        assertThat(events).isEmpty();
    }

    @Test
    void aListenerThatFailsDoesNotFailTheCrawlOrStopTheNextListener() {
        InMemoryCrawlEvents bus = new InMemoryCrawlEvents();
        bus.onCompleted(event -> {
            throw new IllegalStateException("alerts down");
        });
        bus.onCompleted(events::add);
        CrawlResult result = new CrawlResult(Instant.EPOCH, List.of(), 1);

        Optional<CrawlResult> got = new LockedCrawl(crawlReturning(result), FREE, purge(), bus, CLOCK).crawlIfIdle();

        assertThat(got).contains(result);
        assertThat(events).hasSize(1);
    }

    @Test
    void aBusThatThrowsOutOfPublishStillDoesNotFailTheCrawl() {
        CrawlEvents broken = new CrawlEvents() {
            @Override
            public void publish(CrawlCompleted event) {
                throw new IllegalStateException("bus down");
            }

            @Override
            public void onCompleted(java.util.function.Consumer<CrawlCompleted> listener) {
            }
        };
        CrawlResult result = new CrawlResult(Instant.EPOCH, List.of(), 1);

        Optional<CrawlResult> got = new LockedCrawl(crawlReturning(result), FREE, purge(), broken, CLOCK).crawlIfIdle();

        assertThat(got).contains(result);
    }
}
