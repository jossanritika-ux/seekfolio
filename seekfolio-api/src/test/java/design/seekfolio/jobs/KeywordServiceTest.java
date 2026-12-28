package design.seekfolio.jobs;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The caches of {@link KeywordService}: one scan for the phrases not yet known, nothing for a repeat. */
class KeywordServiceTest {

    private final List<List<String>> scans = new ArrayList<>();
    private final Map<String, PostingKeywordStore.Posting> postings = new HashMap<>();
    /** Stands in for a scan {@link ScanLimiter} turned away or PostgreSQL cancelled. */
    private boolean scanUnavailable;
    private MovableClock clock;
    private KeywordService service;

    @BeforeEach
    void setUp() {
        clock = new MovableClock(Instant.parse("2026-12-20T10:00:00Z"));
        postings.put("gh-a-1", new PostingKeywordStore.Posting("Acme", "Remote", PostingKeywordsTest.POSTING));
        postings.put("gh-a-2", new PostingKeywordStore.Posting("Acme", "Remote",
                "Requirements\n- Product analytics\n- Kotlin\n"));
        PostingKeywordStore store = new PostingKeywordStore() {
            @Override
            public Optional<Posting> findOpen(String id) {
                return Optional.ofNullable(postings.get(id));
            }

            @Override
            public Frequencies documentFrequencies(List<String> terms) {
                scans.add(List.copyOf(terms));
                if (scanUnavailable) {
                    throw new ScanUnavailableException("scan rejected: what=keyword-frequencies rejectedSoFar=1");
                }
                Map<String, Integer> df = new HashMap<>();
                terms.forEach(t -> df.put(t, t.equals("product analytics") ? 3 : 1));
                return new Frequencies(10, df);
            }
        };
        service = new KeywordService(store, new KeywordProperties(60, 20, Duration.ofHours(6), 1000, 10), clock);
    }

    @Test
    void anUnknownPostingIsEmptyAndScansNothing() {
        assertThat(service.keywordsOf("nope")).isEmpty();
        assertThat(scans).isEmpty();
    }

    @Test
    void oneScanPerNewPostingOnlyForThePhrasesNotYetKnownAndNoneForARepeat() {
        KeywordService.Result first = service.keywordsOf("gh-a-1").orElseThrow();
        assertThat(first.openPostings()).isEqualTo(10);
        assertThat(first.keywords()).isNotEmpty().hasSizeLessThanOrEqualTo(20);
        assertThat(scans).hasSize(1);
        assertThat(scans.get(0)).contains("product analytics").doesNotHaveDuplicates().hasSizeLessThanOrEqualTo(60);

        assertThat(service.keywordsOf("gh-a-1")).contains(first);
        assertThat(scans).hasSize(1);

        service.keywordsOf("gh-a-2");
        assertThat(scans).hasSize(2);
        assertThat(scans.get(1)).containsExactly("kotlin");

        clock.advance(Duration.ofHours(7));
        service.keywordsOf("gh-a-2");
        assertThat(scans).hasSize(3);
        assertThat(scans.get(2)).containsExactlyInAnyOrder("product analytics", "kotlin");
    }

    @Test
    void theResultCacheKeyCarriesTheRuleVersionSoAnOlderAnswerIsNotServed() {
        PostingKeywordStore.Posting posting = postings.get("gh-a-1");
        assertThat(KeywordService.RESULT_VERSION).isGreaterThanOrEqualTo(2);
        assertThat(KeywordService.resultKey("gh-a-1", posting).version()).isEqualTo(KeywordService.RESULT_VERSION);
        assertThat(KeywordService.resultKey("gh-a-1", posting)).isEqualTo(KeywordService.resultKey("gh-a-1", posting));
    }

    @Test
    void aScanThatCannotRunDegradesToNoKeywordsRatherThanFailing() {
        scanUnavailable = true;

        KeywordService.Result degraded = service.keywordsOf("gh-a-1").orElseThrow();

        assertThat(degraded.keywords()).as("the Tailor page reads this as 'not available yet'").isEmpty();
        assertThat(degraded.openPostings()).isZero();
        assertThat(scans).hasSize(1);
    }

    @Test
    void aDegradedAnswerIsNotKeptSoTheNextRequestTriesTheScanAgain() {
        scanUnavailable = true;
        assertThat(service.keywordsOf("gh-a-1").orElseThrow().keywords()).isEmpty();

        scanUnavailable = false;
        KeywordService.Result second = service.keywordsOf("gh-a-1").orElseThrow();

        assertThat(scans).as("the degraded answer was not cached").hasSize(2);
        assertThat(second.keywords()).isNotEmpty();
        assertThat(second.openPostings()).isEqualTo(10);
    }

    @Test
    void aScanThatCannotRunStillReportsTheOpenCountAlreadyKnown() {
        assertThat(service.keywordsOf("gh-a-1").orElseThrow().openPostings()).isEqualTo(10);
        scanUnavailable = true;

        KeywordService.Result degraded = service.keywordsOf("gh-a-2").orElseThrow();

        assertThat(degraded.keywords()).isEmpty();
        assertThat(degraded.openPostings()).as("the count is cached, so it survives the lost scan").isEqualTo(10);
    }

    @Test
    void theCacheIsBounded() {
        TtlCache<String, Integer> cache = new TtlCache<>(2, Duration.ofHours(1), clock);
        cache.put("a", 1);
        cache.put("b", 2);
        cache.get("a");
        cache.put("c", 3);
        assertThat(cache.size()).isEqualTo(2);
        assertThat(cache.get("b")).isNull();
        assertThat(cache.get("a")).isEqualTo(1);
    }

    @Test
    void propertiesHaveSafeDefaults() {
        KeywordProperties defaults = new KeywordProperties(0, 0, null, 0, 0);
        assertThat(defaults).isEqualTo(new KeywordProperties(60, 20, Duration.ofHours(6), 20_000, 500));
        assertThat(new KeywordProperties(10_000, 5, Duration.ofMinutes(5), 1, 1).maxCandidates()).isEqualTo(200);
    }

    private static final class MovableClock extends Clock {
        private Instant now;

        MovableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
