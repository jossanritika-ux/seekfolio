package design.seekfolio.ingest;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.annotation.Scheduled;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CrawlSchedulerTest {

    @Configuration
    static class Services {
        @Bean
        LockedCrawl lockedCrawl() {
            return mock(LockedCrawl.class);
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Services.class, CrawlScheduler.class);

    @Test
    void doesNotExistUnlessEnabled() {
        runner.run(ctx -> {
            assertThat(ctx).doesNotHaveBean(CrawlScheduler.class);
            assertThat(ctx).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class);
        });
        runner.withPropertyValues("seekfolio.ingest.schedule.enabled=false").run(ctx ->
                assertThat(ctx).doesNotHaveBean(CrawlScheduler.class));
    }

    @Test
    void doesNotExistInCrawlModeEvenWhenEnabled() {
        runner.withPropertyValues("seekfolio.ingest.schedule.enabled=true", "seekfolio.mode=crawl").run(ctx -> {
            assertThat(ctx).doesNotHaveBean(CrawlScheduler.class);
            assertThat(ctx).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class);
        });
    }

    @Test
    void existsAndIsScheduledWhenEnabledInServeMode() {
        runner.withPropertyValues("seekfolio.ingest.schedule.enabled=true", "seekfolio.mode=serve",
                "seekfolio.ingest.schedule.initial-delay=PT1H").run(ctx ->
                assertThat(ctx).hasSingleBean(CrawlScheduler.class));
    }

    @Test
    void existsAndIsScheduledWhenEnabled() {
        runner.withPropertyValues("seekfolio.ingest.schedule.enabled=true",
                "seekfolio.ingest.schedule.initial-delay=PT1H").run(ctx -> {
            assertThat(ctx).hasSingleBean(CrawlScheduler.class);
            assertThat(ctx).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class);
            assertThat(ctx.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks()).hasSize(1);
        });
    }

    @Test
    void runsEverySixHoursByDefault() throws NoSuchMethodException {
        Scheduled scheduled = CrawlScheduler.class.getMethod("run").getAnnotation(Scheduled.class);

        assertThat(scheduled.fixedDelayString()).contains("PT6H");
        assertThat(scheduled.initialDelayString()).contains("seekfolio.ingest.schedule.initial-delay");
    }

    @Test
    void aRunCrawlsOnce() {
        LockedCrawl crawl = mock(LockedCrawl.class);
        when(crawl.crawlIfIdle()).thenReturn(Optional.of(new CrawlResult(Instant.EPOCH, List.of(), 0)));

        new CrawlScheduler(crawl).run();

        verify(crawl, times(1)).crawlIfIdle();
    }

    @Test
    void aFailingCrawlNeitherEscapesNorStopsLaterRuns() {
        LockedCrawl crawl = mock(LockedCrawl.class);
        when(crawl.crawlIfIdle()).thenThrow(new IllegalStateException("boom"))
                .thenReturn(Optional.of(new CrawlResult(Instant.EPOCH, List.of(), 0)));
        CrawlScheduler scheduler = new CrawlScheduler(crawl);

        scheduler.run();
        scheduler.run();

        verify(crawl, times(2)).crawlIfIdle();
    }

    @Test
    void aRunThatIsStillGoingMakesTheNextOneSkipInsteadOfOverlapping() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        LockedCrawl crawl = mock(LockedCrawl.class);
        when(crawl.crawlIfIdle()).thenAnswer(invocation -> {
            calls.incrementAndGet();
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return Optional.of(new CrawlResult(Instant.EPOCH, List.of(), 0));
        });
        CrawlScheduler scheduler = new CrawlScheduler(crawl);
        Thread first = new Thread(scheduler::run);
        first.start();
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        scheduler.run(); // while the first is running

        assertThat(calls).hasValue(1);
        release.countDown();
        first.join(5000);
        scheduler.run(); // and runs again once it has finished
        assertThat(calls).hasValue(2);
    }
}
