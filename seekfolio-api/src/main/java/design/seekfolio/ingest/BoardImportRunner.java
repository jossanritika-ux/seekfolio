package design.seekfolio.ingest;

import java.nio.file.Path;
import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Import mode ({@code seekfolio.mode=import-boards}, {@code make import-boards FILE=... LIVE_CRAWL=yes}): reads
 * the seed file, probes each company once, then the application ends. It reaches the real providers, through
 * a polite client that may contact only the three provider hosts and any Workday host the file names. Logs counts only.
 */
@Component
@ConditionalOnProperty(name = "seekfolio.mode", havingValue = "import-boards")
public class BoardImportRunner implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(BoardImportRunner.class);

    private final IngestProperties properties;
    private final BoardRegistry registry;
    private final ProbeMisses misses;
    private final Clock clock;
    private final String file;
    private volatile BoardImport.Report report;

    public BoardImportRunner(IngestProperties properties, BoardRegistry registry, ProbeMisses misses, Clock clock,
            @Value("${seekfolio.import.file:}") String file) {
        this.properties = properties;
        this.registry = registry;
        this.misses = misses;
        this.clock = clock;
        this.file = file;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (file.isBlank()) {
            throw new IllegalStateException("seekfolio.import.file is required");
        }
        BoardImport.Parsed parsed = BoardImport.read(Path.of(file));
        PoliteHttpClient http = new DefaultPoliteHttpClient(parsed.hosts(), properties.http(), clock,
                DefaultPoliteHttpClient.Wiring.production());
        report = new BoardImport(new BoardProber(http, registry, misses, clock)).run(parsed);
        LOG.info("board import finished: lines={} invalid={} duplicates={} hits={} misses={} unknown={} "
                + "skippedRecentMiss={} skippedTakedown={} known={}", report.lines(), report.invalid(),
                report.duplicates(), report.hits(), report.misses(), report.unknown(), report.skippedRecentMiss(),
                report.skippedTakedown(), report.known());
    }

    /** What the run did; for tests. */
    public BoardImport.Report report() {
        return report;
    }
}
