package design.seekfolio.ingest;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * An in-memory {@link BoardRegistry} for tests that need no database. Boards start {@code ACTIVE} and
 * never crawled, so they are due at once; what {@code recordSuccess} and friends are told is kept in
 * public fields for the test to read.
 */
class MemoryBoardRegistry implements BoardRegistry {

    /** One board's row. */
    static final class Row {
        final Board board;
        String status = "ACTIVE";
        String tier = "WARM";
        Instant lastCrawledAt;
        Instant lastDemandedAt;
        int consecutiveFailures;
        Integer openJobs;
        Set<String> countries = Set.of();
        Set<String> families = Set.of();
        long listBytes;

        Row(Board board) {
            this.board = board;
        }
    }

    private final Map<String, Row> rows = new LinkedHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    int maxConsecutiveFailures = 5;
    int schedulableCalls;

    MemoryBoardRegistry(List<Board> boards) {
        boards.forEach(b -> rows.put(b.source(), new Row(b)));
    }

    Row row(Board board) {
        return rows.get(board.source());
    }

    @Override
    public List<Board> activeBoards() {
        return rows.values().stream().filter(r -> r.status.equals("ACTIVE")).map(r -> r.board).toList();
    }

    @Override
    public Optional<Board> find(String provider, String token) {
        return Optional.ofNullable(rows.get(provider + ":" + token)).map(r -> r.board);
    }

    @Override
    public void upsertNew(Board board, String discoveredBy) {
        if (rows.putIfAbsent(board.source(), new Row(board)) == null) {
            listeners.forEach(Runnable::run);
        }
    }

    @Override
    public boolean addProbed(Board board) {
        if (rows.containsKey(board.source())) {
            return false;
        }
        Row row = new Row(board);
        row.status = "NEW";
        row.tier = "COLD";
        rows.put(board.source(), row);
        listeners.forEach(Runnable::run);
        return true;
    }

    @Override
    public boolean takedown(String company) {
        return rows.values().stream().anyMatch(
                r -> r.status.equals("DO_NOT_COLLECT") && r.board.company().equalsIgnoreCase(company));
    }

    @Override
    public Map<String, List<String>> tokensByCompany() {
        Map<String, List<String>> byCompany = new LinkedHashMap<>();
        for (Row r : rows.values()) {
            if (!r.status.equals("DO_NOT_COLLECT")) {
                List<String> tokens = byCompany.computeIfAbsent(r.board.company(), c -> new ArrayList<>());
                if (!r.board.provider().equals("workday")) {
                    tokens.add(r.board.token());
                }
            }
        }
        return byCompany;
    }

    @Override
    public List<BoardState> schedulable() {
        schedulableCalls++;
        List<BoardState> states = new ArrayList<>();
        for (Row r : rows.values()) {
            if (r.status.equals("ACTIVE") || r.status.equals("NEW")) {
                states.add(new BoardState(r.board, r.status, r.tier, r.lastCrawledAt, r.lastDemandedAt,
                        r.openJobs, r.countries, r.families));
            }
        }
        return states;
    }

    @Override
    public OptionalLong sizeCapBytes(Board board) {
        Row r = row(board);
        return r == null || r.listBytes <= 0 ? OptionalLong.empty()
                : OptionalLong.of(BoardHistory.sizeCap(r.listBytes));
    }

    @Override
    public void recordSuccess(Board board, Instant at, int openJobs, Set<String> countries, Set<String> families,
            long listBytes) {
        Row r = row(board);
        r.lastCrawledAt = at;
        r.consecutiveFailures = 0;
        r.openJobs = openJobs;
        r.countries = countries;
        r.families = families;
        r.listBytes = BoardHistory.nextAverage(r.listBytes, listBytes);
        if (r.status.equals("NEW")) {
            r.status = "ACTIVE";
        }
    }

    @Override
    public void recordFailure(Board board, Instant at) {
        Row r = row(board);
        r.lastCrawledAt = at;
        if (++r.consecutiveFailures >= maxConsecutiveFailures) {
            r.status = "DISABLED";
            listeners.forEach(Runnable::run);
        }
    }

    @Override
    public void markDemanded(Collection<Board> boards, Instant at) {
        boards.forEach(b -> row(b).lastDemandedAt = at);
    }

    @Override
    public void onChange(Runnable listener) {
        listeners.add(listener);
    }

    /** Takes a board out of the crawlable list, as a DISABLED status would. */
    void disable(String provider, String token) {
        rows.get(provider + ":" + token).status = "DISABLED";
        listeners.forEach(Runnable::run);
    }
}
