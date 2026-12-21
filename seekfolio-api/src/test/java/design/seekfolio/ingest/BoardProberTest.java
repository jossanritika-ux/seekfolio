package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link BoardProber} against a recording fake client: nothing here can reach a network. */
class BoardProberTest {

    private static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");

    /** Answers from a map of URL to body or status, and remembers every request. */
    private static final class FakeHttp implements PoliteHttpClient {
        final Map<String, String> bodies = new HashMap<>();
        final Map<String, Integer> failures = new HashMap<>();
        final List<String> urls = new ArrayList<>();
        final List<ResponseKind> kinds = new ArrayList<>();

        @Override
        public Reply get(String url, ResponseKind kind) {
            return answer(url, kind);
        }

        @Override
        public Reply post(String url, String jsonBody, ResponseKind kind) {
            return answer(url, kind);
        }

        private Reply answer(String url, ResponseKind kind) {
            urls.add(url);
            kinds.add(kind);
            String host = url.substring("https://".length()).split("/")[0];
            Integer status = failures.get(url);
            if (status != null) {
                throw status == 0 ? SourceUnavailableException.noAnswer(host) : new SourceUnavailableException(host, status);
            }
            String body = bodies.get(url);
            if (body == null) {
                throw new SourceUnavailableException(host, 404);
            }
            return new Reply(body, body.length());
        }
    }

    private final FakeHttp http = new FakeHttp();
    private final MemoryBoardRegistry registry = new MemoryBoardRegistry(List.of());
    private final MemoryProbeMisses misses = new MemoryProbeMisses();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final BoardProber prober = new BoardProber(http, registry, misses, clock);

    private static final String GH = "https://boards-api.greenhouse.io/v1/boards/figma";
    private static final String ASHBY = "https://api.ashbyhq.com/posting-api/job-board/figma";
    private static final String LEVER = "https://api.lever.co/v0/postings/figma?mode=json&limit=1";

    @Test
    void aHitIsInsertedAsNewByAProbeAndStopsTheSearch() {
        http.bodies.put(GH, "{\"name\":\"Figma\"}");

        var board = prober.probe("Figma", List.of("figma"));

        assertThat(board).contains(new Board("greenhouse", "figma", "Figma"));
        assertThat(registry.row(board.get()).status).isEqualTo("NEW");
        assertThat(http.urls).containsExactly(GH);
        assertThat(misses.misses).isEmpty();
    }

    @Test
    void eachProviderIsAskedOnceWithTheSmallSizeCapAndAMissIsRemembered() {
        var board = prober.probe("Figma", List.of("figma", "figma-inc"));

        assertThat(board).isEmpty();
        assertThat(http.urls).containsExactly(GH, ASHBY, LEVER);
        assertThat(http.kinds).containsOnly(PoliteHttpClient.ResponseKind.DETAIL);
        assertThat(misses.misses).containsEntry("figma", NOW);
    }

    @Test
    void aMissIsNotRetriedInsideThirtyDaysButIsAfter() {
        misses.misses.put("figma", NOW.minus(Duration.ofDays(29)));
        assertThat(prober.probeDetailed("Figma", List.of("figma")).outcome())
                .isEqualTo(BoardProber.Outcome.SKIPPED_RECENT_MISS);
        assertThat(http.urls).isEmpty();

        misses.misses.put("figma", NOW.minus(Duration.ofDays(31)));
        assertThat(prober.probeDetailed("Figma", List.of("figma")).outcome()).isEqualTo(BoardProber.Outcome.MISS);
        assertThat(http.urls).hasSize(3);
        assertThat(misses.misses.get("figma")).isEqualTo(NOW);
    }

    @Test
    void aCompanyWithATakedownBoardIsNeverProbedOrAdded() {
        MemoryBoardRegistry withTakedown = new MemoryBoardRegistry(List.of(new Board("lever", "acme", "Acme Corp")));
        withTakedown.row(new Board("lever", "acme", "Acme Corp")).status = "DO_NOT_COLLECT";
        BoardProber p = new BoardProber(http, withTakedown, misses, clock);
        http.bodies.put("https://boards-api.greenhouse.io/v1/boards/acme", "{\"name\":\"Acme\"}");

        var result = p.probeDetailed("  ACME corp ", List.of("acme"));

        assertThat(result.outcome()).isEqualTo(BoardProber.Outcome.SKIPPED_TAKEDOWN);
        assertThat(http.urls).isEmpty();
        assertThat(withTakedown.find("greenhouse", "acme")).isEmpty();
        assertThat(misses.misses).isEmpty();
    }

    @Test
    void aTakedownBoardIsNotRevivedWhenTheSameTokenIsFoundAgain() {
        Board gone = new Board("greenhouse", "figma", "Other Name");
        MemoryBoardRegistry r = new MemoryBoardRegistry(List.of(gone));
        r.row(gone).status = "DO_NOT_COLLECT";
        BoardProber p = new BoardProber(http, r, misses, clock);
        http.bodies.put(GH, "{\"name\":\"Figma\"}");

        p.probe("Figma", List.of("greenhouse:figma"));

        assertThat(http.urls).isEmpty();
        assertThat(r.row(gone).status).isEqualTo("DO_NOT_COLLECT");
    }

    @Test
    void tokenGuessesThatFailTheIdPatternAreNeverRequested() {
        prober.probe("Figma", List.of("../etc/passwd", "a b", "figma/../x", "x?y=1", "lever:bad/token", "workday:a/b"));

        // Nothing valid was left, so only the company's own name is tried.
        assertThat(http.urls).containsExactly(GH, ASHBY, LEVER);
    }

    @Test
    void aCompanyNameThatMakesNoValidTokenSendsNothing() {
        var result = prober.probeDetailed("!!!", List.of("../x"));

        assertThat(http.urls).isEmpty();
        assertThat(result.outcome()).isEqualTo(BoardProber.Outcome.MISS);
    }

    @Test
    void aProviderHintAsksOnlyThatProvider() {
        http.bodies.put("https://api.lever.co/v0/postings/figma?mode=json&limit=1", "[]");

        var board = prober.probe("Figma", List.of("lever:figma"));

        assertThat(board).contains(new Board("lever", "figma", "Figma"));
        assertThat(http.urls).containsExactly(LEVER);
    }

    @Test
    void workdayIsTriedOnlyFromAnExplicitHost() {
        prober.probe("Etsy", List.of("etsy"));
        assertThat(http.urls).noneMatch(u -> u.contains("myworkdayjobs"));

        http.urls.clear();
        http.bodies.put("https://etsy.wd5.myworkdayjobs.com/wday/cxs/etsy/Etsy_Careers/jobs", "{\"total\":3,\"jobPostings\":[]}");
        var board = new BoardProber(http, registry, new MemoryProbeMisses(), clock)
                .probe("Etsy", List.of("workday:etsy.wd5/etsy/Etsy_Careers"));

        assertThat(board).contains(new Board("workday", "etsy", "Etsy", new Board.Workday("etsy.wd5", "etsy", "Etsy_Careers")));
        assertThat(http.urls).containsExactly("https://etsy.wd5.myworkdayjobs.com/wday/cxs/etsy/Etsy_Careers/jobs");
    }

    @Test
    void anUnsafeWorkdayAddressIsDropped() {
        for (String bad : List.of("workday:evil.com/../x/y", "workday:a/b", "workday:../etsy/Site", "workday:a/b/c/d",
                "workday:host/te nant/site", "workday:host/ten.ant/site")) {
            assertThat(BoardProber.Hint.parse(bad)).as(bad).isEmpty();
        }
        assertThat(BoardProber.Hint.parse("workday:etsy.wd5/etsy/Etsy_Careers")).isPresent();
    }

    @Test
    void everyRequestGoesToAProviderHostOnly() {
        prober.probe("Figma", List.of("figma", "greenhouse:other", "ashby:other", "lever:other"));
        new BoardProber(http, registry, new MemoryProbeMisses(), clock)
                .probe("Etsy", List.of("workday:etsy.wd5/etsy/Etsy_Careers"));

        var allowed = BoardProber.hostsFor(List.of(BoardProber.Hint.parse("workday:etsy.wd5/etsy/Etsy_Careers").get()));
        assertThat(allowed).containsExactlyInAnyOrder("boards-api.greenhouse.io", "api.ashbyhq.com", "api.lever.co",
                "etsy.wd5.myworkdayjobs.com");
        assertThat(http.urls).isNotEmpty().allSatisfy(u -> {
            assertThat(u).startsWith("https://");
            assertThat(allowed).contains(u.substring("https://".length()).split("[/?]")[0]);
        });
    }

    @Test
    void aTransientFailureIsNotRememberedAsAMiss() {
        http.failures.put(GH, 503);

        var result = prober.probeDetailed("Figma", List.of("figma"));

        assertThat(result.outcome()).isEqualTo(BoardProber.Outcome.UNKNOWN);
        assertThat(misses.misses).isEmpty();
    }

    @Test
    void anAnswerThatIsNotABoardIsAMissNotAHit() {
        http.bodies.put(GH, "<html>not json</html>");
        http.bodies.put(ASHBY, "{\"unrelated\":1}");
        http.bodies.put(LEVER, "{\"ok\":false}");

        assertThat(prober.probeDetailed("Figma", List.of("figma")).outcome()).isEqualTo(BoardProber.Outcome.MISS);
        assertThat(registry.find("greenhouse", "figma")).isEmpty();
    }

    @Test
    void aBoardAlreadyKnownIsNotAskedAboutAgain() {
        registry.upsertNew(new Board("greenhouse", "figma", "Figma"), "SEED");

        var result = prober.probeDetailed("Figma", List.of("greenhouse:figma"));

        assertThat(result.outcome()).isEqualTo(BoardProber.Outcome.KNOWN);
        assertThat(http.urls).isEmpty();
        assertThat(misses.misses).isEmpty();
    }
}
