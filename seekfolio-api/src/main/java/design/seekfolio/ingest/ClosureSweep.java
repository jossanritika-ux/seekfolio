package design.seekfolio.ingest;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import design.seekfolio.jobs.CrawlSuccessRepository;
import design.seekfolio.jobs.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Closes postings that have vanished from their board.
 *
 * <p>Run by {@link CrawlService} at the end of a crawl, with the boards that crawled
 * <strong>successfully in that crawl</strong>. A board that failed is not passed in at all: it
 * saw none of its postings, which means unknown, not gone.
 *
 * <p>Per board, a posting is closed once it has been absent from the last
 * {@code requiredCrawls} (three) successful crawls of that board. The cutoff handed to
 * {@link JobRepository#closeNotSeenSince} is the start of the oldest of those crawls; a posting
 * seen in it, or in any later one, has {@code last_seen_at} at or after the cutoff and stays open.
 * Until a board has that many successes on record nothing is closed. Unchanged and detail-failed
 * postings were marked seen by the crawl, so they count as present.
 *
 * <p>A board that lists nothing at all while the store holds open postings for it is held: nothing
 * is closed, the crawl is not recorded as a success, and the board's quality entry says so. One
 * empty answer is more likely a broken source than a company that closed every role. A held crawl
 * does not count towards the {@code requiredCrawls}.
 *
 * <p>Closed postings are deleted only by {@link RetentionService}, 60 days after closing by default;
 * until then a later sighting reopens them (see
 * {@link JobRepository#upsertAll}). Logging: board names and counts only.
 */
@Component
public class ClosureSweep {

    private static final Logger LOG = LoggerFactory.getLogger(ClosureSweep.class);

    private final JobRepository jobs;
    private final CrawlSuccessRepository successes;
    private final int requiredCrawls;
    private final int emptyAnswerMinOpen;

    public ClosureSweep(IngestProperties properties, JobRepository jobs, CrawlSuccessRepository successes) {
        this.jobs = jobs;
        this.successes = successes;
        this.requiredCrawls = properties.closure().requiredCrawls();
        this.emptyAnswerMinOpen = properties.closure().emptyAnswerMinOpen();
    }

    /**
     * Sweeps each board in {@code crawled}.
     *
     * @param crawlStart when the crawl started
     * @param crawled    one quality entry per board that crawled successfully in this crawl
     * @return the same entries, with {@link BoardQuality#closureHeld()} set on the boards held back
     */
    public List<BoardQuality> run(Instant crawlStart, List<BoardQuality> crawled) {
        List<BoardQuality> out = new ArrayList<>();
        for (BoardQuality quality : crawled) {
            try {
                out.add(sweep(crawlStart, quality));
            } catch (RuntimeException e) {
                // The crawl itself succeeded; a sweep that could not run only leaves postings open.
                LOG.warn("closure sweep of {} failed: {}", quality.source(), e.getClass().getSimpleName());
                out.add(quality);
            }
        }
        return out;
    }

    private BoardQuality sweep(Instant crawlStart, BoardQuality quality) {
        String source = quality.source();
        if (quality.answeredEmpty() && jobs.countOpen(source) >= emptyAnswerMinOpen) {
            LOG.warn("closure of {} held: the board listed nothing while open postings are stored", source);
            return quality.withClosureHeld();
        }
        successes.record(source, crawlStart, requiredCrawls);
        List<Instant> latest = successes.latest(source, requiredCrawls);
        if (latest.size() < requiredCrawls) {
            return quality;
        }
        jobs.closeNotSeenSince(source, latest.get(requiredCrawls - 1));
        return quality;
    }
}
