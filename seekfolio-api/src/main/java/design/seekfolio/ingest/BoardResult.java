package design.seekfolio.ingest;

import java.util.List;

/**
 * What one board gave on one crawl.
 *
 * @param postings               postings read in full
 * @param unchangedSourceJobIds  postings seen on the board whose detail was deliberately not
 *                               fetched because the source's last-modified stamp equals the
 *                               stored one. They are still listed, so they are not closed
 * @param failedSourceJobIds     postings seen on the board whose detail request failed. They are
 *                               neither stored nor closed and are retried on the next crawl.
 *                               Adapters with no detail request (Ashby, Lever) pass an empty list.
 *                               Closure must treat unchanged and failed ids as seen
 * @param listBytes              size in bytes of the list response read (the largest, when the
 *                               list comes in pages); 0 when the adapter does not know
 */
public record BoardResult(Board board, List<RawPosting> postings, List<String> unchangedSourceJobIds,
        List<String> failedSourceJobIds, long listBytes) {

    /** A result whose list size is not recorded. */
    public BoardResult(Board board, List<RawPosting> postings, List<String> unchangedSourceJobIds,
            List<String> failedSourceJobIds) {
        this(board, postings, unchangedSourceJobIds, failedSourceJobIds, 0);
    }

    public BoardResult {
        postings = List.copyOf(postings);
        unchangedSourceJobIds = List.copyOf(unchangedSourceJobIds);
        failedSourceJobIds = List.copyOf(failedSourceJobIds);
    }
}
