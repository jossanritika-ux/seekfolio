package design.seekfolio.jobs;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The keywords of one open posting ({@link PostingKeywords}), ranked against every open posting.
 *
 * <p>Nothing is loaded in bulk. A request reads its one posting; its candidate phrases (at most
 * {@code seekfolio.keywords.max-candidates}) are looked up in a bounded phrase-to-document-frequency
 * cache, and only the phrases missing from it are counted, all in one scan
 * ({@link PostingKeywordStore#documentFrequencies}), which also refreshes the open-posting count. A
 * posting's answer is kept too, keyed by its id and text, so a repeat costs one single-row read. Every
 * entry expires after {@code seekfolio.keywords.ttl}. The log gets counts and timings, never text.
 *
 * <p>The scan itself is capped by {@link ScanLimiter}. When it cannot run — too many already in flight, or
 * this one cancelled for running past its statement timeout — the answer is no keywords and the open count
 * last known, which the Tailor page reads as "not available yet" and falls back to its skill patterns from.
 * A degraded answer is the right one here; a 500 is not.
 */
@Service
public class KeywordService {

    private static final Logger LOG = LoggerFactory.getLogger(KeywordService.class);

    /** The endpoint's body. */
    public record Result(List<PostingKeywords.Keyword> keywords, int openPostings) {
    }

    /**
     * The version of the answers in the result cache, part of its key: raised whenever {@link PostingKeywords}
     * ranks differently, so an answer worked out by an older rule is never served. 2: skills of the
     * vocabulary first, a few noun phrases after, {@code kind} and {@code aliases}.
     */
    static final int RESULT_VERSION = 2;

    record ResultKey(int version, String id, int textHash) {
    }

    /** The result-cache key of one posting's answer. */
    static ResultKey resultKey(String id, PostingKeywordStore.Posting posting) {
        return new ResultKey(RESULT_VERSION, id, Objects.hash(posting.text(), posting.company(), posting.location()));
    }

    private final PostingKeywordStore store;
    private final KeywordProperties properties;
    private final TtlCache<String, Integer> dfCache;
    private final TtlCache<ResultKey, Result> results;
    private final TtlCache<String, Integer> open;

    public KeywordService(PostingKeywordStore store, KeywordProperties properties, Clock clock) {
        this.store = store;
        this.properties = properties;
        this.dfCache = new TtlCache<>(properties.dfCacheSize(), properties.ttl(), clock);
        this.results = new TtlCache<>(properties.resultCacheSize(), properties.ttl(), clock);
        this.open = new TtlCache<>(1, properties.ttl(), clock);
    }

    /** The keywords of one open posting; empty for an unknown or closed one. */
    public Optional<Result> keywordsOf(String id) {
        long started = System.nanoTime();
        Optional<PostingKeywordStore.Posting> found = store.findOpen(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        PostingKeywordStore.Posting posting = found.get();
        ResultKey key = resultKey(id, posting);
        Result kept = results.get(key);
        if (kept != null) {
            return Optional.of(kept);
        }
        List<PostingKeywords.Candidate> candidates = PostingKeywords.candidates(posting.text(), posting.company(),
                posting.location(), properties.maxCandidates());
        Map<String, Integer> df = new HashMap<>();
        List<String> missing = new ArrayList<>();
        for (PostingKeywords.Candidate c : candidates) {
            Integer d = dfCache.get(c.term());
            if (d == null) {
                if (!missing.contains(c.term())) {
                    missing.add(c.term());
                }
            } else {
                df.put(c.term(), d);
            }
        }
        Integer openCount = open.get("open");
        if (!missing.isEmpty() || openCount == null) {
            PostingKeywordStore.Frequencies scanned;
            try {
                scanned = store.documentFrequencies(missing);
            } catch (ScanUnavailableException e) {
                // Too many scans in flight, or PostgreSQL cancelled this one for running too long. An
                // empty answer is the Tailor page's "not available yet": it falls back to the skill
                // patterns and the person still sees a page, where a 500 would show them an error.
                // Nothing is cached, so the next request tries the scan again.
                LOG.info("keywords not available: reason={} candidates={} scanned={} openPostings={}",
                        e.getClass().getSimpleName(), candidates.size(), missing.size(),
                        openCount == null ? 0 : openCount);
                return Optional.of(new Result(List.of(), openCount == null ? 0 : openCount));
            }
            scanned.df().forEach((term, d) -> {
                dfCache.put(term, d);
                df.put(term, d);
            });
            openCount = scanned.open();
            open.put("open", openCount);
        }
        Result result = new Result(PostingKeywords.rank(candidates, df, openCount, properties.top()), openCount);
        results.put(key, result);
        LOG.info("keywords built: candidates={} scanned={} keywords={} openPostings={} tookMs={}", candidates.size(),
                missing.size(), result.keywords().size(), openCount, (System.nanoTime() - started) / 1_000_000);
        return Optional.of(result);
    }
}
