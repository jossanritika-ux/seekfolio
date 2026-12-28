package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import design.seekfolio.jobs.LogoDomains;

/**
 * Logo domains by source. It is asked once for every posting in a list, so the registry is read at most
 * once every ten minutes; a failed read keeps what was known.
 */
final class RegistryLogoDomains implements LogoDomains {

    private static final Duration KEEP = Duration.ofMinutes(10);

    private final List<Board> configured;
    private final BoardRegistry registry;
    private final Clock clock;
    private Map<String, String> bySource;
    private Instant readAt;

    RegistryLogoDomains(List<Board> configured, BoardRegistry registry, Clock clock) {
        this.configured = configured;
        this.registry = registry;
        this.clock = clock;
    }

    @Override
    public synchronized String forSource(String source) {
        Instant now = clock.instant();
        if (readAt == null || now.isAfter(readAt.plus(KEEP))) {
            Map<String, String> fresh = new HashMap<>();
            add(fresh, configured);
            try {
                add(fresh, registry.activeBoards());
                bySource = fresh;
            } catch (RuntimeException e) {
                if (bySource == null) {
                    bySource = fresh;
                }
            }
            readAt = now;
        }
        return bySource.get(source);
    }

    private static void add(Map<String, String> map, List<Board> boards) {
        for (Board board : boards) {
            if (board.logoDomain() != null) {
                map.put(board.source(), board.logoDomain());
            }
        }
    }
}
