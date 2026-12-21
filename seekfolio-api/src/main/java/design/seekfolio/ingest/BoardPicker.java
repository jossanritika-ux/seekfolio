package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import design.seekfolio.shared.EmergencyFetch.Place;
import design.seekfolio.shared.TitleFamilies;

/**
 * Chooses the boards an emergency fetch reads. An {@code ACTIVE} board scores the overlap of its learned
 * families and countries with the user's, times {@code log(1 + openJobs)}; a board that overlaps in neither
 * is left out. {@code NEW} boards have no history to score, so they take at most a fifth of the slots, the
 * least recently read first. A board read in the last hour, or held by another fetch, is never chosen.
 * The order is fully determined: score, then the oldest read, then the board's name.
 */
public class BoardPicker {

    /** A board read more recently than this is left alone. */
    static final Duration RECENT = Duration.ofHours(1);
    private static final double NEW_SHARE = 0.2;
    private static final List<String> FAMILY_NAMES = List.of("design", "tech", "sales", "marketing");

    private final BoardRegistry registry;
    private final BoardLocks locks;
    private final TitleFamilies families;
    private final Clock clock;

    public BoardPicker(BoardRegistry registry, BoardLocks locks, TitleFamilies families, Clock clock) {
        this.registry = registry;
        this.locks = locks;
        this.families = families;
        this.clock = clock;
    }

    /** At most {@code maxBoards} boards, best first, {@code NEW} ones last. */
    public List<BoardState> pick(Set<String> titles, List<Place> places, int maxBoards) {
        if (maxBoards <= 0) {
            return List.of();
        }
        Instant now = clock.instant();
        Set<String> wantedFamilies = familiesOf(titles);
        Set<String> wantedCountries = new TreeSet<>();
        places.forEach(p -> {
            if (p.country() != null) {
                wantedCountries.add(p.country().toLowerCase(Locale.ROOT));
            }
        });

        record Scored(BoardState state, double score) {
        }
        List<Scored> active = new ArrayList<>();
        List<BoardState> fresh = new ArrayList<>();
        for (BoardState state : registry.schedulable()) {
            if (!"ACTIVE".equals(state.status()) && !"NEW".equals(state.status())) {
                continue;
            }
            if (readRecently(state, now)) {
                continue;
            }
            if ("NEW".equals(state.status())) {
                fresh.add(state);
                continue;
            }
            int overlap = overlap(state.families(), wantedFamilies) + overlap(state.countries(), wantedCountries);
            if (overlap > 0) {
                int open = state.openJobs() == null ? 0 : state.openJobs();
                active.add(new Scored(state, overlap * Math.log(1 + open)));
            }
        }
        active.sort(Comparator.comparingDouble(Scored::score).reversed().thenComparing(s -> order(s.state())).thenComparing(s -> s.state().board().source()));
        fresh.sort(Comparator.comparing(BoardPicker::order).thenComparing(s -> s.board().source()));

        int newSlots = (int) Math.floor(maxBoards * NEW_SHARE);
        List<BoardState> out = new ArrayList<>();
        for (Scored scored : active) {
            if (out.size() >= maxBoards - Math.min(newSlots, fresh.size())) {
                break;
            }
            if (!locked(scored.state())) {
                out.add(scored.state());
            }
        }
        int taken = 0;
        for (BoardState state : fresh) {
            if (taken >= newSlots || out.size() >= maxBoards) {
                break;
            }
            if (!locked(state)) {
                out.add(state);
                taken++;
            }
        }
        return out;
    }

    private static Instant order(BoardState state) {
        return state.lastCrawledAt() == null ? Instant.MIN : state.lastCrawledAt();
    }

    static boolean readRecently(BoardState state, Instant now) {
        return state.lastCrawledAt() != null && state.lastCrawledAt().plus(RECENT).isAfter(now);
    }

    private boolean locked(BoardState state) {
        Optional<BoardLocks.Held> held = locks.tryLock(state.board().source());
        held.ifPresent(BoardLocks.Held::close);
        return held.isEmpty();
    }

    private Set<String> familiesOf(Set<String> titles) {
        Set<String> out = new TreeSet<>();
        for (String title : titles) {
            for (String name : FAMILY_NAMES) {
                if (families.fits(name, title)) {
                    out.add(name);
                }
            }
        }
        return out;
    }

    private static int overlap(Set<String> learned, Set<String> wanted) {
        int n = 0;
        for (String item : learned) {
            if (wanted.contains(item.toLowerCase(Locale.ROOT))) {
                n++;
            }
        }
        return n;
    }
}
