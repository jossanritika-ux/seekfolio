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
 */
public record BoardQuality(String source, int read, int normalized, int skipped, int withPay, int withCountry,
        int detailFailed) {
}
