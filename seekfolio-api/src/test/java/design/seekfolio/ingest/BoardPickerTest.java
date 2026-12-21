package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import design.seekfolio.shared.EmergencyFetch.Place;
import design.seekfolio.shared.TitleFamilies;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BoardPickerTest {

    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final TitleFamilies FAMILIES = (family, title) ->
            family.equals("design") && title.toLowerCase().contains("designer")
                    || family.equals("tech") && title.toLowerCase().contains("engineer");
    private static final List<Place> US = List.of(new Place("US", null, null));

    private final List<String> locked = new ArrayList<>();
    private final BoardLocks locks = id -> {
        if (locked.contains(id)) {
            return Optional.empty();
        }
        return Optional.of(() -> { });
    };

    private static Board board(String token) {
        return new Board("greenhouse", token, token);
    }

    private MemoryBoardRegistry registry(Board... boards) {
        return new MemoryBoardRegistry(List.of(boards));
    }

    private static void learned(MemoryBoardRegistry registry, Board board, int open, Set<String> countries,
            Set<String> families) {
        MemoryBoardRegistry.Row row = registry.row(board);
        row.openJobs = open;
        row.countries = countries;
        row.families = families;
    }

    private List<String> pick(MemoryBoardRegistry registry, int max) {
        return new BoardPicker(registry, locks, FAMILIES, CLOCK).pick(Set.of("Product Designer"), US, max).stream()
                .map(s -> s.board().token()).toList();
    }

    @Test
    void theRightFamilyAndCountryRankFirst() {
        Board both = board("both");
        Board familyOnly = board("familyonly");
        Board neither = board("neither");
        MemoryBoardRegistry registry = registry(neither, familyOnly, both);
        learned(registry, both, 50, Set.of("US"), Set.of("design"));
        learned(registry, familyOnly, 50, Set.of("DE"), Set.of("design"));
        learned(registry, neither, 50, Set.of("DE"), Set.of("tech"));

        assertThat(pick(registry, 10)).containsExactly("both", "familyonly");
    }

    @Test
    void moreOpenJobsRankHigherAtEqualOverlap() {
        Board small = board("small");
        Board large = board("large");
        MemoryBoardRegistry registry = registry(small, large);
        learned(registry, small, 3, Set.of("US"), Set.of("design"));
        learned(registry, large, 300, Set.of("US"), Set.of("design"));

        assertThat(pick(registry, 10)).containsExactly("large", "small");
    }

    @Test
    void recentlyReadLockedAndUncrawlableBoardsNeverAppear() {
        Board recent = board("recent");
        Board held = board("held");
        Board paused = board("paused");
        Board disabled = board("disabled");
        Board ok = board("ok");
        MemoryBoardRegistry registry = registry(recent, held, paused, disabled, ok);
        for (Board b : List.of(recent, held, paused, disabled, ok)) {
            learned(registry, b, 10, Set.of("US"), Set.of("design"));
        }
        registry.row(recent).lastCrawledAt = NOW.minusSeconds(30 * 60);
        registry.row(paused).status = "PAUSED";
        registry.row(disabled).status = "DISABLED";
        locked.add(held.source());

        assertThat(pick(registry, 10)).containsExactly("ok");
    }

    @Test
    void aBoardReadMoreThanAnHourAgoIsAllowed() {
        Board old = board("old");
        MemoryBoardRegistry registry = registry(old);
        learned(registry, old, 10, Set.of("US"), Set.of("design"));
        registry.row(old).lastCrawledAt = NOW.minusSeconds(61 * 60);

        assertThat(pick(registry, 10)).containsExactly("old");
    }

    @Test
    void newBoardsTakeAtMostAFifthOfTheSlots() {
        List<Board> boards = new ArrayList<>();
        MemoryBoardRegistry registry = null;
        for (int i = 0; i < 10; i++) {
            boards.add(board("a" + i));
            boards.add(board("n" + i));
        }
        registry = registry(boards.toArray(Board[]::new));
        for (int i = 0; i < 10; i++) {
            learned(registry, boards.get(2 * i), 10, Set.of("US"), Set.of("design"));
            registry.row(boards.get(2 * i + 1)).status = "NEW";
        }

        List<String> picked = pick(registry, 10);

        assertThat(picked).hasSize(10);
        assertThat(picked.stream().filter(t -> t.startsWith("n"))).hasSize(2);
        assertThat(picked.subList(0, 8)).allMatch(t -> t.startsWith("a"));
    }

    @Test
    void newBoardsDoNotFillSlotsTheyMayNotHave() {
        Board fresh1 = board("n1");
        Board fresh2 = board("n2");
        MemoryBoardRegistry registry = registry(fresh1, fresh2);
        registry.row(fresh1).status = "NEW";
        registry.row(fresh2).status = "NEW";

        assertThat(pick(registry, 5)).hasSize(1);
    }

    @Test
    void tiesGoToTheOldestReadThenTheNameAndTheOrderIsStable() {
        Board a = board("aaa");
        Board b = board("bbb");
        Board c = board("ccc");
        MemoryBoardRegistry registry = registry(c, b, a);
        for (Board x : List.of(a, b, c)) {
            learned(registry, x, 10, Set.of("US"), Set.of("design"));
        }
        registry.row(a).lastCrawledAt = NOW.minusSeconds(3 * 3600);
        registry.row(b).lastCrawledAt = NOW.minusSeconds(7 * 3600);

        assertThat(pick(registry, 10)).containsExactly("ccc", "bbb", "aaa");
        assertThat(pick(registry, 10)).containsExactly("ccc", "bbb", "aaa");
    }

    @Test
    void aLockTakenWhileCheckingIsReleasedAgain() {
        Set<String> open = new HashSet<>();
        BoardLocks tracking = id -> {
            open.add(id);
            return Optional.of(() -> open.remove(id));
        };
        Board x = board("x");
        MemoryBoardRegistry registry = registry(x);
        learned(registry, x, 10, Set.of("US"), Set.of("design"));

        new BoardPicker(registry, tracking, FAMILIES, CLOCK).pick(Set.of("Product Designer"), US, 5);

        assertThat(open).isEmpty();
    }

    @Test
    void nothingIsPickedForZeroSlots() {
        Board x = board("x");
        MemoryBoardRegistry registry = registry(x);
        learned(registry, x, 10, Set.of("US"), Set.of("design"));

        assertThat(pick(registry, 0)).isEmpty();
    }
}
