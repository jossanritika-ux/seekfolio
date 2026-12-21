package design.seekfolio.ingest;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BoardSchedulerTest {

    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");

    private final MemoryBoardRegistry registry = new MemoryBoardRegistry(List.of());
    private final BoardScheduler scheduler = new BoardScheduler(registry, new IngestProperties(List.of()));

    private Board board(String token, String status, String tier, Duration crawledAgo, Duration demandedAgo) {
        Board board = new Board("greenhouse", token, token);
        registry.upsertNew(board, "SEED");
        MemoryBoardRegistry.Row row = registry.row(board);
        row.status = status;
        row.tier = tier;
        row.lastCrawledAt = crawledAgo == null ? null : NOW.minus(crawledAgo);
        row.lastDemandedAt = demandedAgo == null ? null : NOW.minus(demandedAgo);
        return board;
    }

    private List<String> due(int budget) {
        return scheduler.dueBoards(NOW, budget).stream().map(Board::token).toList();
    }

    @Test
    void aHotBoardIsDueAfterSixHoursNotFive() {
        board("five", "ACTIVE", "HOT", Duration.ofHours(5), Duration.ofDays(1));
        board("six", "ACTIVE", "HOT", Duration.ofHours(6), Duration.ofDays(1));
        assertThat(due(10)).containsExactly("six");
    }

    @Test
    void aWarmBoardIsDueAfterADay() {
        board("early", "ACTIVE", "WARM", Duration.ofHours(23), null);
        board("due", "ACTIVE", "WARM", Duration.ofHours(24), null);
        assertThat(due(10)).containsExactly("due");
    }

    @Test
    void aColdBoardIsDueAfterSevenDays() {
        board("early", "ACTIVE", "COLD", Duration.ofDays(6), null);
        board("due", "ACTIVE", "COLD", Duration.ofDays(7), null);
        assertThat(due(10)).containsExactly("due");
    }

    @Test
    void demandOlderThanFourteenDaysNoLongerMakesABoardHot() {
        board("stale", "ACTIVE", "HOT", Duration.ofHours(7), Duration.ofDays(15));
        board("recent", "ACTIVE", "WARM", Duration.ofHours(7), Duration.ofDays(13));
        assertThat(due(10)).containsExactly("recent");
    }

    @Test
    void aNewBoardNeverReadIsDueAtOnceAndOnlyOnce() {
        board("fresh", "NEW", "WARM", null, null);
        assertThat(due(10)).containsExactly("fresh");

        registry.row(new Board("greenhouse", "fresh", "fresh")).lastCrawledAt = NOW.minus(Duration.ofMinutes(1));
        assertThat(due(10)).isEmpty();
    }

    @Test
    void disabledPausedAndDoNotCollectBoardsAreNeverDue() {
        for (String status : List.of("DISABLED", "PAUSED", "DO_NOT_COLLECT")) {
            board(status.toLowerCase().replace('_', '-'), status, "HOT", null, Duration.ofDays(1));
        }
        assertThat(due(10)).isEmpty();
    }

    @Test
    void theBudgetCapsTheCountAndTheMostOverdueComeFirst() {
        IntStream.range(0, 5).forEach(i -> board("b" + i, "ACTIVE", "WARM", Duration.ofHours(30 + i), null));
        board("never", "ACTIVE", "WARM", null, null);

        assertThat(due(3)).containsExactly("never", "b4", "b3");
    }
}
