package design.seekfolio.accounts;

import design.seekfolio.shared.CrawlEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Runs the credential cleanup when a crawl has ended. It depends on {@link PurgeListener} so it registers
 * after it. A failure is logged by exception class only (a message could carry a row) and never reaches
 * the crawl.
 */
@Component
@ConditionalOnProperty(name = "seekfolio.accounts.cleanup.enabled", havingValue = "true", matchIfMissing = true)
class CredentialCleanupListener {

    private static final Logger LOG = LoggerFactory.getLogger(CredentialCleanupListener.class);

    CredentialCleanupListener(CrawlEvents events, CredentialCleanupService cleanup, PurgeListener afterPurge) {
        events.onCompleted(event -> {
            try {
                cleanup.run(event.finishedAt());
            } catch (RuntimeException e) {
                LOG.error("credential cleanup failed: {}", e.getClass().getSimpleName());
            }
        });
    }
}
