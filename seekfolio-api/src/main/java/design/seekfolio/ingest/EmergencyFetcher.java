package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import design.seekfolio.shared.EmergencyFetch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * A small crawl of a few boards for one user. Per board it only upserts what the board lists and marks
 * its other ids seen (the same pipeline as the normal crawl, {@link CrawlService#fetchOnly}). It never runs
 * {@link ClosureSweep}, never records a crawl success and leaves the board's registry row alone: its
 * {@code last_crawled_at}, tier, failure count and learned history stay as the normal crawl left them, so an
 * emergency fetch can neither delay the board's next normal crawl nor count towards three successful crawls.
 *
 * <p>A board that has since been locked by another fetch, was read in the last hour, or is no longer
 * {@code NEW} or {@code ACTIVE} is skipped and reported as {@code ok=false, skipped=true} with no jobs; a board that fails is {@code ok=false, skipped=false}. One board failing
 * never stops the others. Logs hold counts and board names only. It exists only in crawl-worker mode: the
 * serving API has no way to fetch a board.
 */
@Service
@ConditionalOnProperty(name = "seekfolio.mode", havingValue = "crawl-worker")
public class EmergencyFetcher implements EmergencyFetch {

    private static final Logger LOG = LoggerFactory.getLogger(EmergencyFetcher.class);

    private final BoardPicker picker;
    private final BoardRegistry registry;
    private final BoardLocks locks;
    private final CrawlService crawl;
    private final Clock clock;

    public EmergencyFetcher(BoardRegistry registry, BoardLocks locks, JobFamilies families, CrawlService crawl,
            Clock clock) {
        this.picker = new BoardPicker(registry, locks, families, clock);
        this.registry = registry;
        this.locks = locks;
        this.crawl = crawl;
        this.clock = clock;
    }

    @Override
    public FetchPlan plan(Set<String> titles, List<Place> places, int maxBoards) {
        List<PlannedBoard> boards = picker.pick(titles, places, maxBoards).stream()
                .map(s -> new PlannedBoard(s.board().source(), s.board().company(), s.board().logoDomain()))
                .toList();
        return new FetchPlan(boards);
    }

    @Override
    public void run(FetchPlan plan, Consumer<BoardOutcome> progress) {
        Map<String, BoardState> states = registry.schedulable().stream()
                .collect(Collectors.toMap(s -> s.board().source(), s -> s, (a, b) -> a));
        for (PlannedBoard planned : plan.boards()) {
            progress.accept(fetch(planned, states.get(planned.boardId())));
        }
    }

    private BoardOutcome fetch(PlannedBoard planned, BoardState state) {
        Instant at = clock.instant();
        if (state == null || BoardPicker.readRecently(state, at)) {
            LOG.info("emergency fetch skips board {}: not crawlable now", planned.boardId());
            return skipped(planned);
        }
        try {
            Optional<BoardLocks.Held> lock = locks.tryLock(planned.boardId());
            if (lock.isEmpty()) {
                LOG.info("emergency fetch skips board {}: fetched elsewhere", planned.boardId());
                return skipped(planned);
            }
            try (BoardLocks.Held held = lock.get()) {
                int stored = crawl.fetchOnly(state.board(), at);
                LOG.info("emergency fetched {}: stored={}", planned.boardId(), stored);
                return outcome(planned, true, stored);
            }
        } catch (RuntimeException e) {
            LOG.warn("emergency fetch of {} failed: {}", planned.boardId(), CrawlService.describe(e));
            return outcome(planned, false, 0);
        }
    }

    private static BoardOutcome outcome(PlannedBoard planned, boolean ok, int jobs) {
        return new BoardOutcome(planned.boardId(), planned.company(), planned.logoDomain(), ok, false, jobs);
    }

    private static BoardOutcome skipped(PlannedBoard planned) {
        return new BoardOutcome(planned.boardId(), planned.company(), planned.logoDomain(), false, true, 0);
    }
}
