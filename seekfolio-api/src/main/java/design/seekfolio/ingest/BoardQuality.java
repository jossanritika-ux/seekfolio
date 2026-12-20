package design.seekfolio.ingest;

/**
 * How well one board parsed in one crawl. Counts only: nothing of a posting is ever kept here,
 * so a record can be logged or returned freely.
 *
 * @param source       the board, {@code "<provider>:<boardToken>"}
 * @param read         postings the adapter returned in full
 * @param normalized   of those, postings that became a job and were stored
 * @param skipped      {@code read - normalized}: dropped by the normalizer, or beyond the per-board cap
 * @param withPay      stored jobs with a salary
 * @param withCountry  stored jobs with a country
 * @param detailFailed postings whose detail request failed; retried on the next crawl
 * @param answeredEmpty the board listed nothing at all: no postings read, none unchanged, none failed
 * @param closureHeld  the board answered empty while the store holds open postings for it, so the
 *                     closure sweep skipped it: an empty answer is suspicious, not proof they are gone
 * @param listBytes    size of the list response actually read (the largest one, for a board that is
 *                     read in pages); 0 when unknown
 * @param nearCap      {@code listBytes} is more than {@code size-warning-ratio} of the list response
 *                     limit: the board is outgrowing it and the limit should be raised before it fails
 */
public record BoardQuality(String source, int read, int normalized, int skipped, int withPay, int withCountry,
        int detailFailed, boolean answeredEmpty, boolean closureHeld, long listBytes,
        boolean nearCap) {

    /** A board that listed something, and whose closure has not been held. */
    public BoardQuality(String source, int read, int normalized, int skipped, int withPay, int withCountry,
            int detailFailed) {
        this(source, read, normalized, skipped, withPay, withCountry, detailFailed, false, false, 0, false);
    }

    /** A board whose list size is not recorded. */
    public BoardQuality(String source, int read, int normalized, int skipped, int withPay, int withCountry,
            int detailFailed, boolean answeredEmpty, boolean closureHeld) {
        this(source, read, normalized, skipped, withPay, withCountry, detailFailed, answeredEmpty, closureHeld, 0,
                false);
    }

    BoardQuality withClosureHeld() {
        return new BoardQuality(source, read, normalized, skipped, withPay, withCountry, detailFailed,
                answeredEmpty, true, listBytes, nearCap);
    }
}
