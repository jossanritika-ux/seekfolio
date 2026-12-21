package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import design.seekfolio.jobs.CrawlStatus;
import design.seekfolio.jobs.CrawlStatusRepository;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobPersistenceException;
import design.seekfolio.jobs.JobRawStore;
import design.seekfolio.jobs.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Reads every configured board and stores what it finds.
 *
 * <p>Boards are independent: one that cannot be read, or whose postings cannot be stored, is named
 * in {@link CrawlResult#failedSources()} and never stops the others. Per board: what the store
 * already has is offered to the adapter so unchanged postings are not fetched again; the postings
 * it returns are normalised and upserted; the ids it saw but did not read (unchanged, or detail
 * failed) are marked seen so that nothing present on the board looks gone; and the raw payloads
 * are kept.
 *
 * <p>A board held by another fetch (an emergency fetch) is skipped, neither failed nor swept. Its lock is
 * held for the whole of its crawl and always released.
 *
 * <p>This class <strong>never closes</strong> a posting itself. At the end of the crawl it hands
 * the boards that crawled successfully, and only those, to {@link ClosureSweep}; a failed board is
 * unknown, not gone.
 *
 * <p>Logging: board names, counts, a near-cap board's list size and limit in bytes and, for the two exception types whose messages are written to
 * carry none, the message. Never a URL, a payload or any posting text.
 */
@Service
public class CrawlService {

    private static final List<String> FAMILY_NAMES = List.of("design", "tech", "sales", "marketing");

    private static final Logger LOG = LoggerFactory.getLogger(CrawlService.class);

    private final BoardRegistry registry;
    private final BoardScheduler scheduler;
    private final int runBudget;
    private final JobFamilies families;
    private final Map<String, SourceAdapter> adapters;
    private final Normalizer normalizer;
    private final JobRepository jobs;
    private final JobRawStore rawStore;
    private final CrawlStatusRepository statusRepository;
    private final ClosureSweep closureSweep;
    private final Clock clock;
    private final Sleeper sleeper;
    private final BoardLocks locks;
    private final int maxPostingsPerBoard;
    private final Duration workdayRefresh;
    private final Duration stagger;
    private final long maxListBytes;
    private final double sizeWarningRatio;

    @Autowired
    public CrawlService(IngestProperties properties, List<SourceAdapter> adapters, Normalizer normalizer,
            JobRepository jobs, JobRawStore rawStore, CrawlStatusRepository statusRepository, ClosureSweep closureSweep,
            Clock clock, BoardRegistry registry, BoardLocks locks) {
        this(properties, adapters, normalizer, jobs, rawStore, statusRepository, closureSweep, clock, registry, locks,
                Sleeper.THREAD);
    }

    CrawlService(IngestProperties properties, List<SourceAdapter> adapters, Normalizer normalizer,
            JobRepository jobs, JobRawStore rawStore, CrawlStatusRepository statusRepository, ClosureSweep closureSweep,
            Clock clock, BoardRegistry registry, BoardLocks locks, Sleeper sleeper) {
        this.registry = registry;
        this.scheduler = new BoardScheduler(registry, properties);
        this.runBudget = properties.tiers().runBudget();
        this.families = new JobFamilies(properties);
        this.adapters = adapters.stream().collect(Collectors.toMap(SourceAdapter::provider, Function.identity()));
        this.normalizer = normalizer;
        this.jobs = jobs;
        this.rawStore = rawStore;
        this.statusRepository = statusRepository;
        this.closureSweep = closureSweep;
        this.clock = clock;
        this.sleeper = sleeper;
        this.locks = locks;
        this.maxPostingsPerBoard = properties.maxPostingsPerBoard();
        this.workdayRefresh = Duration.ofDays(properties.workdayRefreshDays());
        this.stagger = properties.schedule().stagger();
        this.maxListBytes = properties.http().maxListResponseSize().toBytes();
        this.sizeWarningRatio = properties.http().sizeWarningRatio();
    }

    /** Crawls the boards that are due in turn, one after another with a short pause between them, and records the outcome. */
    public CrawlResult crawlAll() {
        Instant start = clock.instant();
        List<Board> boards = scheduler.dueBoards(start, runBudget);
        List<String> failed = new ArrayList<>();
        List<BoardQuality> quality = new ArrayList<>();
        int upserted = 0;
        for (int i = 0; i < boards.size(); i++) {
            Board board = boards.get(i);
            if (i > 0 && !pauseBetweenBoards()) {
                boards.subList(i, boards.size()).forEach(b -> failed.add(b.source()));
                break;
            }
            try {
                Optional<BoardLocks.Held> lock = locks.tryLock(board.source());
                if (lock.isEmpty()) {
                    LOG.info("board {} is being fetched elsewhere; skipped this run", board.source());
                    continue;
                }
                try (BoardLocks.Held held = lock.get()) {
                    Crawled crawled = ListCap.with(registry.sizeCapBytes(board), () -> crawlBoard(board, start));
                    BoardQuality q = crawled.quality();
                    registry.recordSuccess(board, start, crawled.openJobs(), crawled.countries(), crawled.families(),
                            q.listBytes());
                    quality.add(q);
                    upserted += q.normalized();
                    LOG.info("crawled {}: read={} normalized={} skipped={} withPay={} withCountry={} detailFailed={}",
                            q.source(), q.read(), q.normalized(), q.skipped(), q.withPay(), q.withCountry(),
                            q.detailFailed());
                    if (q.nearCap()) {
                        LOG.warn("board {} list response is {} bytes, limit {}", q.source(), q.listBytes(), maxListBytes);
                    }
                }
            } catch (RuntimeException e) {
                failed.add(board.source());
                recordFailure(board, start);
                LOG.warn("board {} failed: {}", board.source(), describe(e));
            }
        }
        List<BoardQuality> swept = closureSweep.run(start, quality);
        statusRepository.save(new CrawlStatus(start, failed));
        return new CrawlResult(start, failed, upserted, swept);
    }

    /**
     * Reads one board and stores what it finds: upsert and mark seen, nothing else. No closure sweep,
     * no success record, no registry history, no change to the board's schedule. This is the whole of
     * an emergency fetch of the board; the caller holds the board's lock.
     *
     * @return how many postings were stored
     * @throws RuntimeException when the board cannot be read or its postings cannot be stored
     */
    int fetchOnly(Board board, Instant at) {
        return ListCap.with(registry.sizeCapBytes(board), () -> crawlBoard(board, at)).quality().normalized();
    }

    /** What a crawl of one board read, for its quality entry and the registry's history of it. */
    private record Crawled(BoardQuality quality, int openJobs, Set<String> countries, Set<String> families) {
    }

    private void recordFailure(Board board, Instant start) {
        try {
            registry.recordFailure(board, start);
        } catch (RuntimeException e) {
            LOG.warn("board {} failure not recorded: {}", board.source(), describe(e));
        }
    }

    private boolean pauseBetweenBoards() {
        if (stagger.isZero()) {
            return true;
        }
        try {
            sleeper.sleep(stagger.toMillis());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private Crawled crawlBoard(Board board, Instant start) {
        SourceAdapter adapter = adapters.get(board.provider());
        if (adapter == null) {
            throw new IllegalStateException("no adapter for provider " + board.provider());
        }
        BoardResult result = adapter.fetch(board, known(board, start));

        List<RawPosting> read = result.postings();
        List<RawPosting> kept = read.size() > maxPostingsPerBoard ? read.subList(0, maxPostingsPerBoard) : read;
        List<Job> stored = new ArrayList<>();
        List<JobRawStore.Entry> payloads = new ArrayList<>();
        for (RawPosting posting : kept) {
            Optional<Job> job = normalizer.normalize(posting);
            if (job.isPresent()) {
                stored.add(job.get());
                payloads.add(new JobRawStore.Entry(job.get().source(), job.get().sourceJobId(), posting.rawPayload()));
            }
        }
        jobs.upsertAll(stored);
        rawStore.upsertAll(payloads.stream().filter(e -> e.payload() != null && !e.payload().isEmpty()).toList(), start);

        // Seen on the board without being stored this time: not closed by a later sweep.
        Set<String> seen = new LinkedHashSet<>(result.unchangedSourceJobIds());
        seen.addAll(result.failedSourceJobIds());
        read.subList(kept.size(), read.size()).forEach(p -> seen.add(p.sourceJobId()));
        if (!seen.isEmpty()) {
            jobs.markSeen(board.source(), seen, start);
        }

        int withPay = (int) stored.stream().filter(j -> j.salary() != null).count();
        int withCountry = (int) stored.stream().filter(j -> j.country() != null).count();
        boolean nearCap = result.listBytes() > maxListBytes * sizeWarningRatio;
        BoardQuality quality = new BoardQuality(board.source(), read.size(), stored.size(), read.size() - stored.size(),
                withPay, withCountry, result.failedSourceJobIds().size(), read.isEmpty() && seen.isEmpty(), false,
                result.listBytes(), nearCap);
        Set<String> countries = new TreeSet<>();
        stored.forEach(j -> countries.addAll(j.countries()));
        Set<String> seenFamilies = new TreeSet<>();
        for (Job job : stored) {
            for (String name : FAMILY_NAMES) {
                if (this.families.fits(name, job.title())) {
                    seenFamilies.add(name);
                }
            }
        }
        return new Crawled(quality, stored.size() + seen.size(), countries, seenFamilies);
    }

    /**
     * What the store has for this board. A Workday posting has no change stamp, so it is known only
     * while its stored payload is younger than the refresh period; an older one is read again.
     */
    private KnownPostings known(Board board, Instant start) {
        Map<String, Instant> stamps = new HashMap<>(jobs.findSourceUpdatedAt(board.source()));
        if ("workday".equals(board.provider())) {
            stamps.keySet().removeAll(rawStore.findStale(board.source(), start.minus(workdayRefresh)));
        }
        return id -> stamps.containsKey(id) ? Optional.of(new KnownPosting(stamps.get(id))) : Optional.empty();
    }

    /** The message only where it is known to be free of source content; the class name otherwise. */
    static String describe(RuntimeException e) {
        boolean safe = e instanceof SourceUnavailableException || e instanceof JobPersistenceException;
        return safe ? e.getClass().getSimpleName() + ": " + e.getMessage() : e.getClass().getSimpleName();
    }
}
