package design.seekfolio.ingest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Copies the configured boards ({@code seekfolio.ingest.boards}) into the registry at start-up. Idempotent:
 * a board already in the table is left as it is, so a status or tier changed later is never reset. Absent
 * when Flyway is switched off (the unit-test profile), since there is then no table to fill.
 */
@Component
@Order(0)
@ConditionalOnProperty(name = "spring.flyway.enabled", havingValue = "true", matchIfMissing = true)
public class BoardSeeder implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(BoardSeeder.class);

    private final IngestProperties properties;
    private final BoardRegistry registry;

    public BoardSeeder(IngestProperties properties, BoardRegistry registry) {
        this.properties = properties;
        this.registry = registry;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed();
    }

    /** Adds every configured board the registry does not hold yet. */
    public void seed() {
        properties.boards().forEach(board -> registry.upsertNew(board, "SEED"));
        LOG.info("board registry seeded from {} configured boards", properties.boards().size());
    }
}
