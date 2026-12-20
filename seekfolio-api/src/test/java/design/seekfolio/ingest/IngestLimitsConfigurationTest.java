package design.seekfolio.ingest;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.util.unit.DataSize;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The limits the crawl observes come from {@code seekfolio.ingest.*}, not from constants in the
 * code, and the shipped {@code application.yml} states each of them.
 */
class IngestLimitsConfigurationTest {

    @EnableConfigurationProperties(IngestProperties.class)
    static class Config {
    }

    private static IngestProperties bound(String... overrides) {
        IngestProperties[] out = new IngestProperties[1];
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Config.class)
                .withPropertyValues(overrides)
                .run(ctx -> out[0] = ctx.getBean(IngestProperties.class));
        return out[0];
    }

    @Test
    void theShippedConfigurationStatesEveryLimit() {
        IngestProperties p = bound();

        assertThat(p.maxPostingsPerBoard()).isEqualTo(2000);
        assertThat(p.workdayRefreshDays()).isEqualTo(7);
        IngestProperties.Http http = p.http();
        assertThat(http.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(http.totalTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(http.maxListResponseSize()).isEqualTo(DataSize.ofMegabytes(32));
        assertThat(http.maxDetailResponseSize()).isEqualTo(DataSize.ofMegabytes(2));
        assertThat(http.sizeWarningRatio()).isEqualTo(0.5);
        assertThat(http.requestsPerSecond()).isEqualTo(2.0);
        assertThat(http.burst()).isEqualTo(2);
        assertThat(http.maxRetries()).isEqualTo(3);
        assertThat(http.backoffBase()).isEqualTo(Duration.ofMillis(500));
        assertThat(http.retryAfterCap()).isEqualTo(Duration.ofSeconds(60));
        assertThat(http.circuitFailureThreshold()).isEqualTo(5);
        assertThat(http.circuitOpenFor()).isEqualTo(Duration.ofMinutes(5));
        assertThat(http.maxRedirects()).isEqualTo(3);
        assertThat(http.robotsTtl()).isEqualTo(Duration.ofHours(24));
        assertThat(http.robotsFailureTtl()).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void theShippedConfigurationStatesTheClosureLimitsAndNonsenseFallsBack() {
        IngestProperties.Closure closure = bound().closure();
        assertThat(closure.requiredCrawls()).isEqualTo(3);
        assertThat(closure.emptyAnswerMinOpen()).isEqualTo(1);

        IngestProperties.Closure fallback = new IngestProperties.Closure(0, -2);
        assertThat(fallback.requiredCrawls()).isEqualTo(3);
        assertThat(fallback.emptyAnswerMinOpen()).isEqualTo(1);
        assertThat(bound("seekfolio.ingest.closure.required-crawls=5").closure().requiredCrawls()).isEqualTo(5);
    }

    @Test
    void theScheduleIsOffByDefaultAndRunsEverySixHours() {
        IngestProperties.Schedule schedule = bound().schedule();

        assertThat(schedule.enabled()).isFalse();
        assertThat(schedule.interval()).isEqualTo(Duration.ofHours(6));
        assertThat(schedule.initialDelay()).isEqualTo(Duration.ofMinutes(1));
        assertThat(schedule.stagger()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void everyLimitCanBeChangedFromConfiguration() {
        IngestProperties p = bound(
                "seekfolio.ingest.max-postings-per-board=50",
                "seekfolio.ingest.workday-refresh-days=3",
                "seekfolio.ingest.http.requests-per-second=0.5",
                "seekfolio.ingest.http.max-list-response-size=1MB",
                "seekfolio.ingest.http.max-detail-response-size=64KB",
                "seekfolio.ingest.http.size-warning-ratio=0.8",
                "seekfolio.ingest.http.max-retries=1",
                "seekfolio.ingest.http.circuit-open-for=10m",
                "seekfolio.ingest.schedule.enabled=true");

        assertThat(p.maxPostingsPerBoard()).isEqualTo(50);
        assertThat(p.workdayRefreshDays()).isEqualTo(3);
        assertThat(p.http().requestsPerSecond()).isEqualTo(0.5);
        assertThat(p.http().maxListResponseSize()).isEqualTo(DataSize.ofMegabytes(1));
        assertThat(p.http().maxDetailResponseSize()).isEqualTo(DataSize.ofKilobytes(64));
        assertThat(p.http().sizeWarningRatio()).isEqualTo(0.8);
        assertThat(p.http().maxRetries()).isEqualTo(1);
        assertThat(p.http().circuitOpenFor()).isEqualTo(Duration.ofMinutes(10));
        assertThat(p.schedule().enabled()).isTrue();
    }

    @Test
    void missingOrNonsenseValuesFallBackToSafeDefaultsNeverToUnlimited() {
        IngestProperties p = new IngestProperties(List.of(), -1, 0, null, null);
        assertThat(p.maxPostingsPerBoard()).isEqualTo(2000);
        assertThat(p.workdayRefreshDays()).isEqualTo(7);

        IngestProperties.Http http = new IngestProperties.Http(Duration.ZERO, Duration.ofSeconds(-1), null, null, null,
                -5.0, 0, -1, null, null, 0, null, -2, null, null);
        assertThat(http.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(http.totalTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(http.requestsPerSecond()).isEqualTo(2.0);
        assertThat(http.burst()).isEqualTo(2);
        assertThat(http.maxRetries()).isEqualTo(3);
        assertThat(http.circuitFailureThreshold()).isEqualTo(5);
        assertThat(http.maxRedirects()).isEqualTo(3);
        assertThat(http.maxListResponseSize()).isEqualTo(DataSize.ofMegabytes(32));
        assertThat(http.maxDetailResponseSize()).isEqualTo(DataSize.ofMegabytes(2));
        assertThat(http.sizeWarningRatio()).isEqualTo(0.5);
    }

    @Test
    void nonsenseSizeLimitsFallBackToTheDefaultsNeverToUnlimited() {
        for (Double ratio : new Double[] {0.0, -1.0, 1.5, Double.NaN}) {
            IngestProperties.Http http = new IngestProperties.Http(null, null, DataSize.ofBytes(0),
                    DataSize.ofBytes(-1), ratio, null, null, null, null, null, null, null, null, null, null);
            assertThat(http.maxListResponseSize()).isEqualTo(DataSize.ofMegabytes(32));
            assertThat(http.maxDetailResponseSize()).isEqualTo(DataSize.ofMegabytes(2));
            assertThat(http.sizeWarningRatio()).isEqualTo(0.5);
        }
        assertThat(new IngestProperties.Http(null, null, null, null, 1.0, null, null, null, null, null, null, null,
                null, null, null).sizeWarningRatio()).isEqualTo(1.0);
    }
}
