package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import design.seekfolio.jobs.JobRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RetentionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static IngestProperties days(Integer closedDays) {
        return new IngestProperties(List.of(), null, null, null, null, null, null, null,
                new IngestProperties.Retention(closedDays));
    }

    @Test
    void defaultsToSixtyDays() {
        assertThat(new IngestProperties(List.of()).retention().closedDays()).isEqualTo(60);
    }

    @Test
    void aNegativeNumberStopsTheStartUp() {
        assertThatThrownBy(() -> new IngestProperties.Retention(-1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("seekfolio.ingest.retention.closed-days");
    }

    @Test
    void deletesWhatWasClosedBeforeTheCutoffInBatchesOf500() {
        JobRepository jobs = mock(JobRepository.class);
        when(jobs.deleteClosedBefore(any(), anyInt())).thenReturn(7);

        assertThat(new RetentionService(days(60), jobs, CLOCK).purgeExpired()).isEqualTo(7);

        verify(jobs).deleteClosedBefore(Instant.parse("2026-10-21T12:00:00Z"), 500);
    }

    @Test
    void zeroDisablesIt() {
        JobRepository jobs = mock(JobRepository.class);

        assertThat(new RetentionService(days(0), jobs, CLOCK).purgeExpired()).isZero();

        verify(jobs, never()).deleteClosedBefore(any(), anyInt());
    }

    @Test
    void aFailureDoesNotFailTheCrawl() {
        JobRepository jobs = mock(JobRepository.class);
        when(jobs.deleteClosedBefore(any(), anyInt())).thenThrow(new IllegalStateException("boom"));

        assertThat(new RetentionService(days(60), jobs, CLOCK).purgeExpired()).isZero();
    }
}
