package design.seekfolio.accounts;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the credential cleanup once a day while the web server is up, so a site whose crawl runs rarely
 * still deletes expired sessions and sign-in tokens. Only in a web application; the crawl process cleans
 * up through {@link CredentialCleanupListener}. Switched off with {@code seekfolio.accounts.cleanup.enabled=false}.
 */
@Component
@EnableScheduling
@ConditionalOnWebApplication
@ConditionalOnProperty(name = "seekfolio.accounts.cleanup.enabled", havingValue = "true", matchIfMissing = true)
class CredentialCleanupScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(CredentialCleanupScheduler.class);

    private final CredentialCleanupService cleanup;
    private final Clock clock;

    CredentialCleanupScheduler(CredentialCleanupService cleanup, Clock clock) {
        this.cleanup = cleanup;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${seekfolio.accounts.cleanup.interval:P1D}",
            initialDelayString = "${seekfolio.accounts.cleanup.initial-delay:PT10M}")
    void run() {
        try {
            cleanup.run(clock.instant());
        } catch (RuntimeException e) {
            LOG.error("credential cleanup failed: {}", e.getClass().getSimpleName());
        }
    }
}
