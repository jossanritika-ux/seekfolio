package design.seekfolio.ingest;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Probe mode ({@code seekfolio.mode=probe-boards}, {@code make probe-boards LIVE_CRAWL=yes}): for every company
 * already in the registry, looks for its boards at the providers it is not yet known on, using its known tokens
 * as guesses, then the application ends. It reaches the real providers through a polite client that may contact
 * only the three provider hosts. Logs counts only.
 */
@Component
@ConditionalOnProperty(name = "seekfolio.mode", havingValue = "probe-boards")
public class BoardProbeRunner implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(BoardProbeRunner.class);

    private final IngestProperties properties;
    private final BoardRegistry registry;
    private final ProbeMisses misses;
    private final Clock clock;
    private volatile BoardImport.Report report;

    public BoardProbeRunner(IngestProperties properties, BoardRegistry registry, ProbeMisses misses, Clock clock) {
        this.properties = properties;
        this.registry = registry;
        this.misses = misses;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        PoliteHttpClient http = new DefaultPoliteHttpClient(BoardProber.PROVIDER_HOSTS, properties.http(), clock,
                DefaultPoliteHttpClient.Wiring.production());
        BoardProber prober = new BoardProber(http, registry, misses, clock);
        List<BoardImport.Seed> seeds = registry.tokensByCompany().entrySet().stream()
                .map((Map.Entry<String, List<String>> e) -> new BoardImport.Seed(e.getKey(), e.getValue())).toList();
        report = new BoardImport(prober).run(new BoardImport.Parsed(seeds, seeds.size(), 0, 0));
        LOG.info("board probe finished: companies={} hits={} misses={} unknown={} skippedRecentMiss={} "
                + "skippedTakedown={} known={}", seeds.size(), report.hits(), report.misses(), report.unknown(),
                report.skippedRecentMiss(), report.skippedTakedown(), report.known());
    }

    /** What the run did; for tests. */
    public BoardImport.Report report() {
        return report;
    }
}
