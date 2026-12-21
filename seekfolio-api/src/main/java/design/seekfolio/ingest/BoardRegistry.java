package design.seekfolio.ingest;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Optional;
import java.util.Set;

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

    /**
     * Adds a board a probe found as {@code NEW}, tier {@code COLD}, discovered by {@code PROBE}, unless its
     * provider and token are already there; an existing row is left exactly as it is.
     *
     * @return whether a row was added
     */
    boolean addProbed(Board board);

    /** Whether any board of this company (name compared ignoring case) is {@code DO_NOT_COLLECT}. */
    boolean takedown(String company);

    /**
     * The tokens of each company's boards that are not {@code DO_NOT_COLLECT}, keyed by company name. A
     * Workday board contributes its company but no token, because a Workday address is never guessed.
     */
    Map<String, List<String>> tokensByCompany();

    /** Every {@code NEW} or {@code ACTIVE} board with its crawl history: the boards the scheduler chooses from. */
    List<BoardState> schedulable();

    /** The list-response cap learned for this board, empty until a crawl has measured it. */
    OptionalLong sizeCapBytes(Board board);

    /**
     * Records a crawl that read the board: its open job count, the countries and job families seen
     * (added to those already known), the list size (folded into the average, which sets the cap), a
     * reset failure counter, the tier it now belongs in and, for a {@code NEW} board, status {@code ACTIVE}.
     */
    void recordSuccess(Board board, Instant at, int openJobs, Set<String> countries, Set<String> families,
            long listBytes);

    /** Records a crawl that could not read the board; at the failure limit it becomes {@code DISABLED}. */
    void recordFailure(Board board, Instant at);

    /** Notes that a user needed these boards: they are {@code HOT} for the next 14 days. */
    void markDemanded(Collection<Board> boards, Instant at);

    /** Calls {@code listener} after every change that can alter which boards are crawlable. */
    default void onChange(Runnable listener) {
    }
}
