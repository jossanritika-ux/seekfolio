package design.seekfolio.ingest;

/**
 * Reads one provider's boards. An adapter builds every URL it requests from {@link Board}
 * configuration and an id it has validated, never from a URL the payload supplies, and sends
 * all traffic through {@link PoliteHttpClient}.
 */
public interface SourceAdapter {

    /** The {@link Board#provider()} this adapter reads. */
    String provider();

    /**
     * Fetches one board.
     *
     * @param known what the store has for this board, used to skip detail fetches that cannot
     *              have changed
     * @throws SourceUnavailableException when the board cannot be read at all. One bad posting
     *                                    never fails a board; it is skipped
     */
    BoardResult fetch(Board board, KnownPostings known);
}
