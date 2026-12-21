package design.seekfolio.ingest;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Which boards are due for a crawl. A board is {@code HOT} while a user wanted it in the last 14 days,
 * otherwise it takes its stored tier. A tier has an interval; a board is due when its last attempt is
 * that old. A board never read is due at once. Only {@code NEW} and {@code ACTIVE} boards are ever
 * returned, the most overdue first, and no more than the budget.
 */
public class BoardScheduler {

    /** How long after a user wanted a board it stays {@code HOT}. */
    public static final Duration HOT_FOR = Duration.ofDays(14);

    private final BoardRegistry registry;
    private final IngestProperties.Tiers tiers;

    public BoardScheduler(BoardRegistry registry, IngestProperties properties) {
        this.registry = registry;
        this.tiers = properties.tiers();
    }

    public List<Board> dueBoards(Instant now, int budget) {
        return registry.schedulable().stream()
                .filter(s -> "NEW".equals(s.status()) || "ACTIVE".equals(s.status()))
                .filter(s -> dueAt(s, now).compareTo(now) <= 0)
                .sorted(Comparator.comparing((BoardState s) -> dueAt(s, now)))
                .limit(Math.max(0, budget))
                .map(BoardState::board)
                .toList();
    }

    private Instant dueAt(BoardState state, Instant now) {
        if (state.lastCrawledAt() == null) {
            return Instant.MIN;
        }
        return state.lastCrawledAt().plus(intervalOf(state, now));
    }

    private Duration intervalOf(BoardState state, Instant now) {
        boolean hot = state.lastDemandedAt() != null && state.lastDemandedAt().plus(HOT_FOR).isAfter(now);
        if (hot) {
            return tiers.hot();
        }
        return "COLD".equals(state.tier()) ? tiers.cold() : tiers.warm();
    }
}
