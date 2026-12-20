package design.seekfolio.ingest;

import java.util.List;

/**
 * What one board gave on one crawl.
 *
 * @param postings               postings read in full
 * @param unchangedSourceJobIds  postings seen on the board whose detail was deliberately not
 *                               fetched because the source's last-modified stamp equals the
 *                               stored one. They are still listed, so they are not closed
 */
public record BoardResult(Board board, List<RawPosting> postings, List<String> unchangedSourceJobIds) {

    public BoardResult {
        postings = List.copyOf(postings);
        unchangedSourceJobIds = List.copyOf(unchangedSourceJobIds);
    }
}
