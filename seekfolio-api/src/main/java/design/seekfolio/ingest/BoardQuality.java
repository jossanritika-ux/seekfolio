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
 */
public record BoardQuality(String source, int read, int normalized, int skipped, int withPay, int withCountry,
        int detailFailed, boolean answeredEmpty, boolean closureHeld) {

    /** A board that listed something, and whose closure has not been held. */
    public BoardQuality(String source, int read, int normalized, int skipped, int withPay, int withCountry,
            int detailFailed) {
        this(source, read, normalized, skipped, withPay, withCountry, detailFailed, false, false);
    }

    BoardQuality withClosureHeld() {
        return new BoardQuality(source, read, normalized, skipped, withPay, withCountry, detailFailed,
                answeredEmpty, true);
    }
}
