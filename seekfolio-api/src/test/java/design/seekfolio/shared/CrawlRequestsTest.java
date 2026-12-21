package design.seekfolio.shared;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import design.seekfolio.shared.CrawlRequests.State;
import design.seekfolio.shared.CrawlRequests.Status;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CrawlRequestsTest {

    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");

    @Test
    void anOpenRequestBlocksTheSameDemandWhateverItsAge() {
        assertThat(new Status("f", State.QUEUED).blocksRepeat(NOW)).isTrue();
        assertThat(new Status("f", State.RUNNING).blocksRepeat(NOW)).isTrue();
    }

    @Test
    void aFinishedRequestBlocksItForTwentyFourHoursOnly() {
        assertThat(new Status("f", State.DONE, NOW.minus(Duration.ofHours(23))).blocksRepeat(NOW)).isTrue();
        assertThat(new Status("f", State.FAILED, NOW.minus(Duration.ofHours(1))).blocksRepeat(NOW)).isTrue();
        assertThat(new Status("f", State.DONE, NOW.minus(Duration.ofHours(24))).blocksRepeat(NOW)).isFalse();
        assertThat(new Status("f", State.FAILED, NOW.minus(Duration.ofHours(25))).blocksRepeat(NOW)).isFalse();
    }

    @Test
    void theDefaultProgressTellsTheStateAndNoBoards() {
        CrawlRequests only = new CrawlRequests() {
            @Override
            public void enqueue(UUID userId, Demand demand) {
            }

            @Override
            public Optional<Status> statusOf(UUID userId) {
                return Optional.of(new Status("f", State.RUNNING));
            }
        };

        assertThat(only.progressOf(UUID.randomUUID())).hasValueSatisfying(progress -> {
            assertThat(progress.state()).isEqualTo(State.RUNNING);
            assertThat(progress.boards()).isEmpty();
        });
        assertThat(only.purgeFinishedBefore(NOW)).isZero();
        assertThat(new CrawlRequests.Demand(Set.of("a"), List.of()).fingerprint()).isNotBlank();
    }
}
