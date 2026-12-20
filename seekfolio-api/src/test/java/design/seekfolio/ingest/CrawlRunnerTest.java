package design.seekfolio.ingest;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CrawlRunnerTest {

    @Configuration
    static class Services {
        @Bean
        LockedCrawl lockedCrawl() {
            return mock(LockedCrawl.class);
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Services.class, CrawlRunner.class);

    @Test
    void existsOnlyInCrawlMode() {
        runner.run(ctx -> assertThat(ctx).doesNotHaveBean(CrawlRunner.class));
        runner.withPropertyValues("seekfolio.mode=serve").run(ctx ->
                assertThat(ctx).doesNotHaveBean(CrawlRunner.class));
        runner.withPropertyValues("seekfolio.mode=crawl").run(ctx ->
                assertThat(ctx).hasSingleBean(CrawlRunner.class));
    }

    @Test
    void runsExactlyOneCrawl() {
        LockedCrawl crawl = mock(LockedCrawl.class);
        when(crawl.crawlIfIdle()).thenReturn(Optional.empty());

        new CrawlRunner(crawl).run(new DefaultApplicationArguments());

        verify(crawl, times(1)).crawlIfIdle();
    }

    @Test
    void aCrawlSkippedForAnotherRunningOneIsNotAFailure() {
        LockedCrawl crawl = mock(LockedCrawl.class);
        when(crawl.crawlIfIdle()).thenReturn(Optional.empty());

        assertThatCode(() -> new CrawlRunner(crawl).run(new DefaultApplicationArguments()))
                .doesNotThrowAnyException();
    }

    @Test
    void aCrawlThatCouldNotRunFailsTheRunSoTheProcessExitsNonZero() {
        LockedCrawl crawl = mock(LockedCrawl.class);
        when(crawl.crawlIfIdle()).thenThrow(new IllegalStateException("database unreachable"));

        assertThatThrownBy(() -> new CrawlRunner(crawl).run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class);
    }
}
