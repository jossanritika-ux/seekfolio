package design.seekfolio.ingest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** An in-memory {@link BoardRegistry} whose boards are all active, for tests that need no database. */
class MemoryBoardRegistry implements BoardRegistry {

    private final List<Board> boards;

    MemoryBoardRegistry(List<Board> boards) {
        this.boards = new ArrayList<>(boards);
    }

    @Override
    public List<Board> activeBoards() {
        return List.copyOf(boards);
    }

    @Override
    public Optional<Board> find(String provider, String token) {
        return boards.stream().filter(b -> b.provider().equals(provider) && b.token().equals(token)).findFirst();
    }

    @Override
    public void upsertNew(Board board, String discoveredBy) {
        if (find(board.provider(), board.token()).isEmpty()) {
            boards.add(board);
        }
    }

    /** Takes a board out of the active list, as a DISABLED status would. */
    void disable(String provider, String token) {
        boards.removeIf(b -> b.provider().equals(provider) && b.token().equals(token));
    }
}
