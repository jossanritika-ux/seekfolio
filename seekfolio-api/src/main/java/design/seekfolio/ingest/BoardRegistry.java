package design.seekfolio.ingest;

import java.util.List;
import java.util.Optional;

/**
 * The boards the crawl may read, held in the database. The configured list is only the seed
 * ({@link BoardSeeder}); a board is crawled and its host allowed only while its status is {@code ACTIVE}.
 */
public interface BoardRegistry {

    /** Every {@code ACTIVE} board, oldest first. */
    List<Board> activeBoards();

    /** The board with this provider and token, whatever its status. */
    Optional<Board> find(String provider, String token);

    /**
     * Adds the board as {@code ACTIVE} in tier {@code WARM} unless its provider and token are already
     * there; an existing row is left exactly as it is, so a {@code DISABLED} or {@code DO_NOT_COLLECT}
     * board is never revived.
     *
     * @param discoveredBy {@code SEED} or {@code PROBE}
     */
    void upsertNew(Board board, String discoveredBy);
}
