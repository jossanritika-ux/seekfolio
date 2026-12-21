package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import design.seekfolio.jobs.CrawlLock;
import design.seekfolio.shared.CrawlEvents;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LockedCrawlTest {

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

    private static LockedCrawl crawlOf(CrawlService service, CrawlLock lock, RetentionService retention) {
        return new LockedCrawl(service, lock, retention, mock(CrawlEvents.class), Clock.systemUTC());
    }

    private static List<String> logged(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(LockedCrawl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void crawlsOnceWhenTheLockIsFree() {
        CrawlService service = mock(CrawlService.class);
        RetentionService retention = mock(RetentionService.class);
        CrawlResult result = new CrawlResult(Instant.EPOCH, List.of("lever:x"), 3);
        when(service.crawlAll()).thenReturn(result);

        Optional<CrawlResult> got = crawlOf(service, FREE, retention).crawlIfIdle();

        assertThat(got).contains(result);
        verify(service).crawlAll();
    }

    @Test
    void purgesExpiredPostingsAfterTheCrawlInsideTheLock() {
        CrawlService service = mock(CrawlService.class);
        RetentionService retention = mock(RetentionService.class);
        List<String> order = new java.util.ArrayList<>();
        when(service.crawlAll()).thenAnswer(i -> {
            order.add("crawl");
            return new CrawlResult(Instant.EPOCH, List.of(), 0);
        });
        when(retention.purgeExpired()).thenAnswer(i -> {
            order.add("purge");
            return 0;
        });
        CrawlLock recording = new CrawlLock() {
            @Override
            public <T> Optional<T> runExclusively(Supplier<T> work) {
                order.add("lock");
                T result = work.get();
                order.add("unlock");
                return Optional.ofNullable(result);
            }
        };

        crawlOf(service, recording, retention).crawlIfIdle();

        assertThat(order).containsExactly("lock", "crawl", "purge", "unlock");
    }

    @Test
    void doesNotPurgeWhenAnotherCrawlHoldsTheLock() {
        RetentionService retention = mock(RetentionService.class);

        crawlOf(mock(CrawlService.class), HELD, retention).crawlIfIdle();

        verify(retention, never()).purgeExpired();
    }

    @Test
    void doesNotCrawlWhenAnotherCrawlHoldsTheLockAndLogsOneLineWithNoContent() {
        CrawlService service = mock(CrawlService.class);
        RetentionService retention = mock(RetentionService.class);
        LockedCrawl crawl = crawlOf(service, HELD, retention);

        List<String> lines = logged(() -> assertThat(crawl.crawlIfIdle()).isEmpty());

        verify(service, never()).crawlAll();
        assertThat(lines).containsExactly("crawl already running");
    }

    @Test
    void aCrawlThatFailsIsNotSwallowed() {
        CrawlService service = mock(CrawlService.class);
        RetentionService retention = mock(RetentionService.class);
        when(service.crawlAll()).thenThrow(new IllegalStateException("boom"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> crawlOf(service, FREE, retention).crawlIfIdle())
                .isInstanceOf(IllegalStateException.class);
    }
}
