package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import design.seekfolio.ingest.adapters.AshbyAdapter;
import design.seekfolio.ingest.adapters.GreenhouseAdapter;
import design.seekfolio.ingest.adapters.StubHttp;
import design.seekfolio.jobs.CrawlStatus;
import design.seekfolio.jobs.CrawlStatusRepository;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobPersistenceException;
import design.seekfolio.jobs.JobRawStore;
import design.seekfolio.jobs.JobRepository;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.util.unit.DataSize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The crawl against in-memory stores and hand-made adapters; no database, no network. */
class CrawlServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final Board GH_A = new Board("greenhouse", "alpha", "Alpha");
    private static final Board GH_B = new Board("greenhouse", "bravo", "Bravo");
    private static final Board LEVER_C = new Board("lever", "charlie", "Charlie");

    // ---- fakes ---------------------------------------------------------------------------------

    private static final class MemoryJobs implements JobRepository {
        final Map<String, Job> byKey = new LinkedHashMap<>();
        final List<String> markSeenCalls = new ArrayList<>();
        final Map<String, Set<String>> seenBySource = new HashMap<>();
        final Map<String, Instant> seenAt = new HashMap<>();
        final Map<String, Instant> closedBefore = new HashMap<>();
        RuntimeException upsertFailure;

        @Override
        public void upsertAll(List<Job> jobs) {
            if (upsertFailure != null) {
                throw upsertFailure;
            }
            jobs.forEach(j -> byKey.put(j.source() + "|" + j.sourceJobId(), j));
        }

        @Override
        public void markSeen(String source, Collection<String> ids, Instant at) {
            markSeenCalls.add(source);
            seenBySource.computeIfAbsent(source, s -> new HashSet<>()).addAll(ids);
            seenAt.put(source, at);
        }

        @Override
        public Map<String, Instant> findSourceUpdatedAt(String source) {
            Map<String, Instant> stamps = new HashMap<>();
            byKey.values().stream().filter(j -> j.source().equals(source))
                    .forEach(j -> stamps.put(j.sourceJobId(), j.sourceUpdatedAt()));
            return stamps;
        }

        @Override
        public List<Job> findAllOpen() {
            return List.copyOf(byKey.values());
        }

        @Override
        public List<Job> openJobsFirstSeenAfter(Instant since) {
            return byKey.values().stream().filter(j -> j.firstSeenAt().isAfter(since)).toList();
        }

        @Override
        public Optional<String> findOpenText(String id) {
            return byKey.values().stream().filter(j -> j.id().equals(id)).map(Job::descriptionText).findFirst();
        }

        @Override
        public int countOpen(String source) {
            return findSourceUpdatedAt(source).size();
        }

        @Override
        public void closeNotSeenSince(String source, Instant cutoff) {
            closedBefore.put(source, cutoff);
        }

        @Override
        public int deleteClosedBefore(Instant cutoff, int batchSize) {
            return 0;
        }
    }

    private static final class MemoryRaw implements JobRawStore {
        final List<Entry> stored = new ArrayList<>();
        final List<Instant> fetchedAt = new ArrayList<>();
        Set<String> stale = Set.of();
        Instant staleCutoff;

        @Override
        public void upsertAll(List<Entry> entries, Instant at) {
            stored.addAll(entries);
            if (!entries.isEmpty()) {
                fetchedAt.add(at);
            }
        }

        @Override
        public Set<String> findStale(String source, Instant fetchedBefore) {
            staleCutoff = fetchedBefore;
            return stale;
        }
    }

    private static final class MemoryStatus implements CrawlStatusRepository {
        CrawlStatus saved;

        @Override
        public void save(CrawlStatus status) {
            saved = status;
        }

        @Override
        public Optional<CrawlStatus> find() {
            return Optional.ofNullable(saved);
        }
    }

    private record Adapter(String provider, Function<Board, BoardResult> reads, Map<Board, KnownPostings> seen)
            implements SourceAdapter {
        Adapter(String provider, Function<Board, BoardResult> reads) {
            this(provider, reads, new HashMap<>());
        }

        @Override
        public BoardResult fetch(Board board, KnownPostings known) {
            seen.put(board, known);
            return reads.apply(board);
        }
    }

    private final MemoryJobs jobs = new MemoryJobs();
    private final MemoryRaw raw = new MemoryRaw();
    private final MemoryStatus status = new MemoryStatus();
    private final MemoryCrawlSuccesses successes = new MemoryCrawlSuccesses();
    private final List<Long> pauses = new ArrayList<>();

    private MemoryBoardRegistry registry;
    private final MemoryLocks locks = new MemoryLocks();

    /** In-memory board locks that record what is held and what was released. */
    private static final class MemoryLocks implements BoardLocks {
        final Set<String> taken = new HashSet<>();
        final List<String> released = new ArrayList<>();

        @Override
        public Optional<Held> tryLock(String boardId) {
            if (!taken.add(boardId)) {
                return Optional.empty();
            }
            return Optional.of(() -> {
                taken.remove(boardId);
                released.add(boardId);
            });
        }
    }

    @Test
    void aBoardHeldElsewhereIsSkippedNotFailedAndOthersStillCrawl() {
        List<String> fetched = new ArrayList<>();
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> {
            fetched.add(b.source());
            return read(b);
        });
        CrawlService crawl = service(props(List.of(GH_A, GH_B)), greenhouse);
        locks.taken.add(GH_A.source());

        CrawlResult result = crawl.crawlAll();

        assertThat(fetched).containsExactly(GH_B.source());
        assertThat(result.failedSources()).isEmpty();
        assertThat(locks.taken).containsExactly(GH_A.source());
    }

    @Test
    void theLockIsReleasedWhenTheBoardFailsAndWhenItSucceeds() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> {
            if (b.equals(GH_A)) {
                throw new IllegalStateException("boom");
            }
            return read(b);
        });

        CrawlResult result = service(props(List.of(GH_A, GH_B)), greenhouse).crawlAll();

        assertThat(result.failedSources()).containsExactly(GH_A.source());
        assertThat(locks.released).containsExactlyInAnyOrder(GH_A.source(), GH_B.source());
        assertThat(locks.taken).isEmpty();
    }

    private CrawlService service(IngestProperties properties, SourceAdapter... adapters) {
        registry = new MemoryBoardRegistry(properties.boards());
        return new CrawlService(properties, List.of(adapters), new Normalizer(CLOCK), jobs, raw, status,
                new ClosureSweep(properties, jobs, successes), CLOCK, registry, locks, pauses::add);
    }

    private static IngestProperties props(List<Board> boards) {
        return new IngestProperties(boards, null, null, null,
                new IngestProperties.Schedule(false, null, null, Duration.ofMillis(1)));
    }

    private static RawPosting posting(Board board, String id, String payload) {
        String prefix = switch (board.provider()) {
            case "greenhouse" -> "gh";
            case "lever" -> "lv";
            default -> "xx";
        };
        return new RawPosting(prefix + "-" + board.token() + "-" + id, board.source(), id, board.company(),
                "Product Designer " + id, "Remote", "Remote", "2026-12-18T10:00:00Z", "https://jobs.example/" + id,
                "A plain description " + id, null, null, null, null, payload);
    }

    private static BoardResult read(Board board, RawPosting... postings) {
        return new BoardResult(board, List.of(postings), List.of(), List.of());
    }

    // ---- tiers and learned history ---------------------------------------------------------------

    @Test
    void aBoardNotYetDueIsNotCrawledAndADueOneIs() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b, posting(b, "1", "")));
        CrawlService crawl = service(props(List.of(GH_A, GH_B)), greenhouse);
        registry.row(GH_A).lastCrawledAt = NOW.minus(Duration.ofHours(2));

        CrawlResult result = crawl.crawlAll();

        assertThat(jobs.byKey).containsOnlyKeys("greenhouse:bravo|1");
        assertThat(result.failedSources()).isEmpty();
    }

    @Test
    void aSuccessfulCrawlRecordsTheBoardsHistory() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> new BoardResult(b,
                List.of(posting(b, "1", ""), posting(b, "2", "")), List.of("old-1"), List.of("bad-1"), 4_000_000));
        service(props(List.of(GH_A)), greenhouse).crawlAll();

        MemoryBoardRegistry.Row row = registry.row(GH_A);
        assertThat(row.lastCrawledAt).isEqualTo(NOW);
        assertThat(row.openJobs).isEqualTo(4);
        assertThat(row.families).containsExactly("design");
        assertThat(row.listBytes).isEqualTo(4_000_000);
        assertThat(registry.sizeCapBytes(GH_A)).hasValue(8_000_000);
    }

    @Test
    void aBoardIsCrawledUnderItsLearnedListCap() {
        List<java.util.OptionalLong> seenCaps = new ArrayList<>();
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> {
            seenCaps.add(ListCap.current());
            return read(b, posting(b, "1", ""));
        });
        CrawlService crawl = service(props(List.of(GH_A)), greenhouse);
        registry.row(GH_A).listBytes = 3_000_000;

        crawl.crawlAll();

        assertThat(seenCaps).containsExactly(java.util.OptionalLong.of(6_000_000));
        assertThat(ListCap.current()).isEmpty();
    }

    @Test
    void aFailedCrawlIsRecordedAndFiveInARowDisableTheBoard() {
        SourceAdapter lever = new Adapter("lever", b -> {
            throw new SourceUnavailableException("api.lever.co", 503);
        });
        CrawlService crawl = service(props(List.of(LEVER_C)), lever);

        for (int i = 0; i < 5; i++) {
            registry.row(LEVER_C).lastCrawledAt = null;
            crawl.crawlAll();
        }

        assertThat(registry.row(LEVER_C).consecutiveFailures).isEqualTo(5);
        assertThat(registry.row(LEVER_C).status).isEqualTo("DISABLED");
        assertThat(crawl.crawlAll().quality()).isEmpty();
    }

    @Test
    void theRunBudgetCapsHowManyBoardsOneRunReads() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b, posting(b, "1", "")));
        IngestProperties properties = new IngestProperties(List.of(GH_A, GH_B), null, null, null,
                new IngestProperties.Schedule(false, null, null, Duration.ofMillis(1)), null, null, null, null,
                new IngestProperties.Tiers(null, null, null, null, 1));

        service(properties, greenhouse).crawlAll();

        assertThat(jobs.byKey).hasSize(1);
    }

    // ---- isolation of failures -----------------------------------------------------------------

    @Test
    void oneFailingSourceDoesNotPreventOthersFromStoring() {
        SourceAdapter lever = new Adapter("lever", b -> {
            throw new SourceUnavailableException("api.lever.co", 503);
        });
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b, posting(b, "1", "{\"id\":1}")));
        CrawlService crawl = service(props(List.of(LEVER_C, GH_A, GH_B)), lever, greenhouse);

        CrawlResult result = crawl.crawlAll();

        assertThat(jobs.byKey).containsOnlyKeys("greenhouse:alpha|1", "greenhouse:bravo|1");
        assertThat(result.jobsUpserted()).isEqualTo(2);
        assertThat(raw.stored).extracting(JobRawStore.Entry::source).containsExactly("greenhouse:alpha", "greenhouse:bravo");
    }

    @Test
    void failedSourceNamesAppearInCrawlResult() {
        SourceAdapter lever = new Adapter("lever", b -> {
            throw new SourceUnavailableException("api.lever.co", 503);
        });
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> {
            if (b.equals(GH_B)) {
                throw new IllegalStateException("anything at all");
            }
            return read(b, posting(b, "1", ""));
        });

        CrawlResult result = service(props(List.of(GH_A, LEVER_C, GH_B)), lever, greenhouse).crawlAll();

        assertThat(result.failedSources()).containsExactly("lever:charlie", "greenhouse:bravo");
        assertThat(result.fetchedAt()).isEqualTo(NOW);
        assertThat(status.saved).isEqualTo(new CrawlStatus(NOW, List.of("lever:charlie", "greenhouse:bravo")));
    }

    @Test
    void aBoardWhoseStorageFailsIsFailedAndTheRestStillStore() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b, posting(b, "1", "")));
        jobs.upsertFailure = new JobPersistenceException("upsert failed");
        CrawlService first = service(props(List.of(GH_A)), greenhouse);

        assertThat(first.crawlAll().failedSources()).containsExactly("greenhouse:alpha");
        assertThat(jobs.byKey).isEmpty();

        jobs.upsertFailure = null;
        registry.row(GH_A).lastCrawledAt = null; // the failed attempt would otherwise not be due again yet
        assertThat(first.crawlAll().failedSources()).isEmpty();
    }

    @Test
    void aBoardWithNoAdapterIsFailedNotFatal() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b, posting(b, "1", "")));

        CrawlResult result = service(props(List.of(LEVER_C, GH_A)), greenhouse).crawlAll();

        assertThat(result.failedSources()).containsExactly("lever:charlie");
        assertThat(jobs.byKey).containsOnlyKeys("greenhouse:alpha|1");
    }

    @Test
    void twoAdaptersForOneProviderIsAConfigurationError() {
        SourceAdapter one = new Adapter("greenhouse", b -> read(b));
        SourceAdapter two = new Adapter("greenhouse", b -> read(b));

        assertThatThrownBy(() -> service(props(List.of(GH_A)), one, two)).isInstanceOf(IllegalStateException.class);
    }

    // ---- skipping unchanged detail -------------------------------------------------------------

    @Test
    void greenhouseDetailIsSkippedWhenSourceUpdatedAtUnchanged() {
        Board figma = new Board("greenhouse", "figma", "Figma");
        StubHttp first = StubHttp.fixtures();
        service(props(List.of(figma)), new GreenhouseAdapter(first, CLOCK)).crawlAll();
        assertThat(first.requests()).hasSize(3); // the list, then one detail per posting
        assertThat(jobs.byKey).hasSize(2);
        assertThat(jobs.byKey.values()).allSatisfy(j -> assertThat(j.sourceUpdatedAt()).isNotNull());

        StubHttp second = StubHttp.fixtures();
        CrawlResult again = service(props(List.of(figma)), new GreenhouseAdapter(second, CLOCK)).crawlAll();

        assertThat(second.requests()).containsExactly("https://boards-api.greenhouse.io/v1/boards/figma/jobs");
        assertThat(again.jobsUpserted()).isZero();
        assertThat(jobs.seenBySource.get("greenhouse:figma")).containsExactlyInAnyOrder("6203089004", "6201114004");
    }

    @Test
    void aChangedSourceUpdatedAtFetchesThatDetailAgain() {
        Board figma = new Board("greenhouse", "figma", "Figma");
        service(props(List.of(figma)), new GreenhouseAdapter(StubHttp.fixtures(), CLOCK)).crawlAll();
        String key = "greenhouse:figma|6203089004";
        Job stored = jobs.byKey.get(key);
        jobs.byKey.put(key, Job.of(stored.id(), stored.source(), stored.sourceJobId(), stored.company(), stored.title(),
                stored.location(), stored.workplace(), stored.foreignOnly(), stored.country(), stored.postedAt(),
                stored.postedPrecision(), stored.url(), stored.descriptionText(), stored.salary(),
                stored.sourceUpdatedAt().minusSeconds(60), stored.firstSeenAt(), stored.lastSeenAt(), null));

        StubHttp second = StubHttp.fixtures();
        service(props(List.of(figma)), new GreenhouseAdapter(second, CLOCK)).crawlAll();

        assertThat(second.requests()).containsExactly(
                "https://boards-api.greenhouse.io/v1/boards/figma/jobs",
                "https://boards-api.greenhouse.io/v1/boards/figma/jobs/6203089004?pay_transparency=true");
    }

    @Test
    void postingsSeenButNotReadAreMarkedSeenAndNothingIsClosed() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> new BoardResult(b, List.of(posting(b, "1", "")),
                List.of("unchanged-1", "unchanged-2"), List.of("failed-1")));

        service(props(List.of(GH_A)), greenhouse).crawlAll();

        assertThat(jobs.seenBySource.get("greenhouse:alpha"))
                .containsExactlyInAnyOrder("unchanged-1", "unchanged-2", "failed-1");
        assertThat(jobs.seenAt.get("greenhouse:alpha")).isEqualTo(NOW);
    }

    @Test
    void aBoardWithNothingToMarkSeenMakesNoMarkSeenCall() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b, posting(b, "1", "")));

        service(props(List.of(GH_A)), greenhouse).crawlAll();

        assertThat(jobs.markSeenCalls).isEmpty();
    }

    // ---- raw payloads --------------------------------------------------------------------------

    @Test
    void rawPayloadsAreKeptExceptEmptyOnes() {
        SourceAdapter greenhouse = new Adapter("greenhouse",
                b -> read(b, posting(b, "1", "{\"id\":1}"), posting(b, "2", ""), posting(b, "3", null)));

        service(props(List.of(GH_A)), greenhouse).crawlAll();

        assertThat(raw.stored).containsExactly(new JobRawStore.Entry("greenhouse:alpha", "1", "{\"id\":1}"));
        assertThat(raw.fetchedAt).containsExactly(NOW);
    }

    @Test
    void aPostingTheNormalizerSkipsHasNoPayloadStored() {
        RawPosting untitled = new RawPosting("gh-alpha-9", "greenhouse:alpha", "9", "Alpha", "  ", "Remote", "Remote",
                "2026-12-18T10:00:00Z", "https://jobs.example/9", "d", null, null, null, null, "{\"id\":9}");
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b, untitled, posting(b, "1", "{\"id\":1}")));

        service(props(List.of(GH_A)), greenhouse).crawlAll();

        assertThat(jobs.byKey).containsOnlyKeys("greenhouse:alpha|1");
        assertThat(raw.stored).extracting(JobRawStore.Entry::sourceJobId).containsExactly("1");
    }

    // ---- workday refresh -----------------------------------------------------------------------

    @Test
    void aWorkdayPostingWithAnOldPayloadIsReadAgain() {
        Board workday = new Board("workday", "acme", "Acme", new Board.Workday("acme.wd1", "acme", "External"));
        jobs.byKey.put("workday:acme|R-1", storedJob(workday, "R-1"));
        jobs.byKey.put("workday:acme|R-2", storedJob(workday, "R-2"));
        raw.stale = Set.of("R-2");
        Adapter adapter = new Adapter("workday", b -> read(b));

        service(props(List.of(workday)), adapter).crawlAll();

        KnownPostings known = adapter.seen().get(workday);
        assertThat(known.find("R-1")).isPresent();
        assertThat(known.find("R-2")).as("stale: read again").isEmpty();
        assertThat(known.find("R-3")).isEmpty();
        assertThat(raw.staleCutoff).isEqualTo(NOW.minus(Duration.ofDays(7)));
    }

    @Test
    void theWorkdayRefreshPeriodIsConfigurable() {
        Board workday = new Board("workday", "acme", "Acme", new Board.Workday("acme.wd1", "acme", "External"));
        IngestProperties properties = new IngestProperties(List.of(workday), null, 2, null,
                new IngestProperties.Schedule(false, null, null, Duration.ofMillis(1)));

        service(properties, new Adapter("workday", b -> read(b))).crawlAll();

        assertThat(raw.staleCutoff).isEqualTo(NOW.minus(Duration.ofDays(2)));
    }

    @Test
    void otherProvidersDoNotConsultTheStaleList() {
        Adapter adapter = new Adapter("greenhouse", b -> read(b));
        jobs.byKey.put("greenhouse:alpha|7", storedJob(GH_A, "7"));
        raw.stale = Set.of("7");

        service(props(List.of(GH_A)), adapter).crawlAll();

        assertThat(adapter.seen().get(GH_A).find("7")).isPresent();
        assertThat(raw.staleCutoff).isNull();
    }

    private static Job storedJob(Board board, String id) {
        return Job.of("x-" + id, board.source(), id, board.company(), "Designer", "Remote", "Remote", false, null, NOW,
                design.seekfolio.jobs.PostedPrecision.DATE, "", "", null, null, NOW, NOW, null);
    }

    // ---- caps and parse quality ----------------------------------------------------------------

    @Test
    void stopsReadingABoardAtTheCapAndCountsTheRestAsSkipped() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b, posting(b, "1", ""), posting(b, "2", ""),
                posting(b, "3", ""), posting(b, "4", ""), posting(b, "5", "")));
        IngestProperties properties = new IngestProperties(List.of(GH_A), 2, null, null,
                new IngestProperties.Schedule(false, null, null, Duration.ofMillis(1)));

        CrawlResult result = service(properties, greenhouse).crawlAll();

        assertThat(jobs.byKey).containsOnlyKeys("greenhouse:alpha|1", "greenhouse:alpha|2");
        assertThat(result.jobsUpserted()).isEqualTo(2);
        assertThat(result.quality()).singleElement().satisfies(q -> {
            assertThat(q.read()).isEqualTo(5);
            assertThat(q.normalized()).isEqualTo(2);
            assertThat(q.skipped()).isEqualTo(3);
        });
        // Not stored this time does not mean gone: they are still on the board.
        assertThat(jobs.seenBySource.get("greenhouse:alpha")).containsExactlyInAnyOrder("3", "4", "5");
    }

    @Test
    void parseQualityCountsPostingsAndNeverTheirContent() {
        RawPosting withPay = new RawPosting("gh-alpha-1", "greenhouse:alpha", "1", "Alpha", "Designer", "Remote", "Remote",
                "2026-12-18T10:00:00Z", "https://jobs.example/1", "d", null,
                Salary.of(100_000, 120_000, "USD", PayPeriod.YEAR), null, "US", "{}");
        RawPosting withCountryOnly = new RawPosting("gh-alpha-2", "greenhouse:alpha", "2", "Alpha", "Designer 2", "Berlin",
                "Onsite", "2026-12-18T10:00:00Z", "https://jobs.example/2", "d", null, null, null, "DE", "{}");
        RawPosting plain = new RawPosting("gh-alpha-3", "greenhouse:alpha", "3", "Alpha", "Designer 3", "Nowhere in particular",
                "Remote", "2026-12-18T10:00:00Z", "https://jobs.example/3", "d", null, null, null, null, "{}");
        RawPosting untitled = new RawPosting("gh-alpha-4", "greenhouse:alpha", "4", "Alpha", "", "Remote", "Remote",
                "2026-12-18T10:00:00Z", "https://jobs.example/4", "d", null, null, null, null, "{}");
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> new BoardResult(b,
                List.of(withPay, withCountryOnly, plain, untitled), List.of("5"), List.of("6", "7")));

        BoardQuality quality = service(props(List.of(GH_A)), greenhouse).crawlAll().quality().get(0);

        assertThat(quality).isEqualTo(new BoardQuality("greenhouse:alpha", 4, 3, 1, 1, 2, 2));
    }

    private static final Board ASHBY_D = new Board("ashby", "delta", "Delta");
    private static final String ASHBY_URL = "https://api.ashbyhq.com/posting-api/job-board/delta";

    /** A valid, empty Ashby list of exactly {@code bytes} bytes. */
    private static String listOfSize(int bytes) {
        String shell = "{\"jobs\":[],\"pad\":\"\"}";
        return "{\"jobs\":[],\"pad\":\"" + "x".repeat(bytes - shell.length()) + "\"}";
    }

    private static IngestProperties capped(long listCapBytes, Double ratio, List<Board> boards) {
        IngestProperties.Http http = new IngestProperties.Http(null, null, DataSize.ofBytes(listCapBytes), null, ratio,
                null, null, null, null, null, null, null, null, null, null);
        return new IngestProperties(boards, null, null, http,
                new IngestProperties.Schedule(false, null, null, Duration.ofMillis(1)));
    }

    /** Crawls one real Ashby adapter whose stubbed list is {@code listBytes} long, against a 10,000 byte cap. */
    private BoardQuality crawlAshbyList(int listBytes, Double ratio) {
        StubHttp http = StubHttp.empty().serve(ASHBY_URL, listOfSize(listBytes));
        SourceAdapter ashby = new AshbyAdapter(http, CLOCK);
        return service(capped(10_000, ratio, List.of(ASHBY_D)), ashby).crawlAll().quality().get(0);
    }

    @Test
    void aBoardWhoseListIsSixtyPercentOfTheCapIsFlaggedAndOneAtFortyPercentIsNot() {
        BoardQuality near = crawlAshbyList(6_000, null);
        BoardQuality far = crawlAshbyList(4_000, null);

        assertThat(near.listBytes()).isEqualTo(6_000);
        assertThat(near.nearCap()).isTrue();
        assertThat(far.listBytes()).isEqualTo(4_000);
        assertThat(far.nearCap()).isFalse();
    }

    @Test
    void theWarningThresholdIsStrictlyOverTheConfiguredRatioOfTheListCap() {
        assertThat(crawlAshbyList(5_000, null).nearCap()).as("exactly half is not over half").isFalse();
        assertThat(crawlAshbyList(5_001, null).nearCap()).isTrue();
        assertThat(crawlAshbyList(6_000, 0.7).nearCap()).as("ratio 0.7").isFalse();
        assertThat(crawlAshbyList(7_100, 0.7).nearCap()).isTrue();
    }

    @Test
    void aNearCapBoardIsLoggedOnceWithOnlyItsNameBytesAndCap() {
        Logger logger = (Logger) LoggerFactory.getLogger(CrawlService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            crawlAshbyList(6_000, null);
            crawlAshbyList(4_000, null);

            List<String> warnings = appender.list.stream().filter(e -> e.getLevel() == Level.WARN)
                    .map(ILoggingEvent::getFormattedMessage).toList();
            assertThat(warnings).containsExactly("board ashby:delta list response is 6000 bytes, limit 10000");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void theSizeFlagSurvivesTheClosureHold() {
        BoardQuality held = new BoardQuality("ashby:delta", 0, 0, 0, 0, 0, 0, true, false, 6_000, true).withClosureHeld();

        assertThat(held.closureHeld()).isTrue();
        assertThat(held.listBytes()).isEqualTo(6_000);
        assertThat(held.nearCap()).isTrue();
    }

    @Test
    void aBoardWhoseAdapterDoesNotKnowItsListSizeIsNeverFlagged() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b, posting(b, "1", "{}")));

        BoardQuality quality = service(props(List.of(GH_A)), greenhouse).crawlAll().quality().get(0);

        assertThat(quality.listBytes()).isZero();
        assertThat(quality.nearCap()).isFalse();
    }

    @Test
    void aFailedBoardHasNoQualityEntry() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> {
            throw new SourceUnavailableException("boards-api.greenhouse.io", 500);
        });

        assertThat(service(props(List.of(GH_A)), greenhouse).crawlAll().quality()).isEmpty();
    }

    // ---- closure -------------------------------------------------------------------------------

    private static final Instant EARLIEST = NOW.minus(Duration.ofDays(2));
    private static final Instant EARLIER = NOW.minus(Duration.ofDays(1));

    @Test
    void theSweepRunsForABoardThatCrawledAndNeverForOneThatFailed() {
        successes.record("greenhouse:alpha", EARLIEST, 3);
        successes.record("greenhouse:alpha", EARLIER, 3);
        successes.record("greenhouse:bravo", EARLIEST, 3);
        successes.record("greenhouse:bravo", EARLIER, 3);
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> {
            if (b.equals(GH_B)) {
                throw new SourceUnavailableException("boards-api.greenhouse.io", 500);
            }
            return read(b, posting(b, "1", ""));
        });

        CrawlResult result = service(props(List.of(GH_A, GH_B)), greenhouse).crawlAll();

        assertThat(result.failedSources()).containsExactly("greenhouse:bravo");
        assertThat(jobs.closedBefore).containsOnlyKeys("greenhouse:alpha");
        assertThat(jobs.closedBefore.get("greenhouse:alpha")).isEqualTo(EARLIEST);
        assertThat(successes.latest("greenhouse:bravo", 3)).containsExactly(EARLIER, EARLIEST);
    }

    @Test
    void aBoardThatListedNothingWhileOpenPostingsAreStoredIsHeldAndCounted() {
        successes.record("greenhouse:alpha", EARLIEST, 3);
        successes.record("greenhouse:alpha", EARLIER, 3);
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b, posting(b, "1", "")));
        service(props(List.of(GH_A)), greenhouse).crawlAll();
        jobs.closedBefore.clear();
        successes.bySource.get("greenhouse:alpha").remove(NOW);
        SourceAdapter empty = new Adapter("greenhouse", b -> new BoardResult(b, List.of(), List.of(), List.of()));

        CrawlResult result = service(props(List.of(GH_A)), empty).crawlAll();

        assertThat(jobs.closedBefore).isEmpty();
        assertThat(result.quality()).singleElement().satisfies(q -> {
            assertThat(q.answeredEmpty()).isTrue();
            assertThat(q.closureHeld()).isTrue();
        });
        assertThat(successes.latest("greenhouse:alpha", 3)).containsExactly(EARLIER, EARLIEST);
    }

    // ---- status, pacing, logging ---------------------------------------------------------------

    @Test
    void theStatusReplacesThePreviousOneAfterEveryCrawl() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b));
        CrawlService crawl = service(props(List.of(GH_A)), greenhouse);

        crawl.crawlAll();

        assertThat(status.find()).contains(new CrawlStatus(NOW, List.of()));
    }

    @Test
    void boardsAreCrawledOneAfterAnotherWithAPauseBetweenThem() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b));
        IngestProperties properties = new IngestProperties(List.of(GH_A, GH_B, LEVER_C), null, null, null,
                new IngestProperties.Schedule(false, null, null, Duration.ofSeconds(2)));

        service(properties, greenhouse, new Adapter("lever", b -> read(b))).crawlAll();

        assertThat(pauses).containsExactly(2000L, 2000L);
    }

    @Test
    void anInterruptedCrawlMarksTheBoardsNotReachedAsFailed() {
        SourceAdapter greenhouse = new Adapter("greenhouse", b -> read(b));
        CrawlService crawl = new CrawlService(props(List.of(GH_A, GH_B, LEVER_C)), List.of(greenhouse),
                new Normalizer(CLOCK), jobs, raw, status,
                new ClosureSweep(props(List.of(GH_A, GH_B, LEVER_C)), jobs, successes), CLOCK,
                new MemoryBoardRegistry(List.of(GH_A, GH_B, LEVER_C)), new MemoryLocks(), millis -> {
                    throw new InterruptedException();
                });

        CrawlResult result = crawl.crawlAll();

        assertThat(result.failedSources()).containsExactly("greenhouse:bravo", "lever:charlie");
        assertThat(Thread.interrupted()).as("the interrupt flag is restored").isTrue();
    }

    @Test
    void failureLogsNameTheBoardAndNeverCarryAnythingTheSourceSent() {
        Logger logger = (Logger) LoggerFactory.getLogger(CrawlService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            SourceAdapter greenhouse = new Adapter("greenhouse", b -> {
                if (b.equals(GH_A)) {
                    throw new IllegalStateException("SECRET posting text");
                }
                throw new SourceUnavailableException("boards-api.greenhouse.io", 502);
            });

            service(props(List.of(GH_A, GH_B)), greenhouse).crawlAll();

            List<String> lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertThat(lines).anyMatch(l -> l.contains("greenhouse:alpha") && l.contains("IllegalStateException"));
            assertThat(lines).anyMatch(l -> l.contains("greenhouse:bravo") && l.contains("boards-api.greenhouse.io answered 502"));
            assertThat(lines).noneMatch(l -> l.contains("SECRET"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aCrawlWithNoBoardsStillRecordsAStatus() {
        CrawlResult result = service(props(List.of())).crawlAll();

        assertThat(result).isEqualTo(new CrawlResult(NOW, List.of(), 0));
        assertThat(status.saved).isEqualTo(new CrawlStatus(NOW, List.of()));
    }
}
