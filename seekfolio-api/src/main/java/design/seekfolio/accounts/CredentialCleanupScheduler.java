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
 *
 * <p>The same run also erases the accounts that have served their {@code seekfolio.accounts.purge-after}
 * waiting period. {@link PurgeListener} does that when a crawl ends, but the deployed site never crawls, so
 * without this the seven-day erase the privacy notice promises would never happen — and the address of a
 * deleted account could never sign up again, because a sign-in link is redeemed only against a row with no
 * {@code deleted_at}. Switched off on its own with
 * {@code seekfolio.accounts.cleanup.purge-deleted-accounts=false}.
 *
 * <p>The two are independent. Either failing is logged by exception class only — a driver's message can carry
 * the failing row, which here holds an email address — and neither stops the other or the next day's run.
 */
@Component
@EnableScheduling
@ConditionalOnWebApplication
@ConditionalOnProperty(name = "seekfolio.accounts.cleanup.enabled", havingValue = "true", matchIfMissing = true)
class CredentialCleanupScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(CredentialCleanupScheduler.class);

    private final CredentialCleanupService cleanup;
    private final AccountPurgeService purge;
    private final CleanupProperties properties;
    private final Clock clock;

    CredentialCleanupScheduler(CredentialCleanupService cleanup, AccountPurgeService purge,
            CleanupProperties properties, Clock clock) {
        this.cleanup = cleanup;
        this.purge = purge;
        this.properties = properties;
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
        if (!properties.purgeDeletedAccounts()) {
            return;
        }
        try {
            purge.purgeDueBefore(clock.instant());
        } catch (RuntimeException e) {
            LOG.error("account purge failed: {}", e.getClass().getSimpleName());
        }
    }
}
