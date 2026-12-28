package design.seekfolio.jobs;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** What {@code GET /api/jobs/{id}/keywords} reads from the store. */
public interface PostingKeywordStore {

    /** The text, company and location of one open posting; empty for an unknown or closed one. */
    record Posting(String company, String location, String text) {
    }

    /**
     * How many open postings there are and, for each term, how many of them contain it, in one scan.
     *
     * @param terms phrases in the normal form of {@code PostingKeywords} (lower case words, one space
     *              apart). A posting contains a term when its text, lower-cased with hyphens and slashes
     *              as spaces, contains the term as a substring, every character meaning itself
     */
    record Frequencies(int open, Map<String, Integer> df) {
    }

    Optional<Posting> findOpen(String id);

    Frequencies documentFrequencies(List<String> terms);
}
