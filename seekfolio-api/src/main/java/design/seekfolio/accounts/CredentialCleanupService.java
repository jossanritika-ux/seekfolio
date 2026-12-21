package design.seekfolio.accounts;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Deletes what sign-in no longer needs: sessions past their expiry, and sign-in tokens (an email address
 * and the requester's IP address, also for people with no account) once they have been expired or used for
 * longer than {@code seekfolio.accounts.cleanup.token-grace}. Runs after each crawl
 * ({@link CredentialCleanupListener}) and daily in serve mode ({@link CredentialCleanupScheduler}). Not
 * web-only: the crawl process has no web server. Logs two counts, never a value.
 */
@Service
class CredentialCleanupService {

    private static final Logger LOG = LoggerFactory.getLogger(CredentialCleanupService.class);

    private final AccountLifecycleRepository accounts;
    private final CleanupProperties properties;

    CredentialCleanupService(AccountLifecycleRepository accounts, CleanupProperties properties) {
        this.accounts = accounts;
        this.properties = properties;
    }

    /**
     * Deletes every session that expired before {@code now}.
     *
     * @return how many sessions were removed
     */
    int purgeExpiredSessions(Instant now) {
        return accounts.purgeExpiredSessions(now);
    }

    /**
     * Deletes every token that expired, or was used, before {@code now} minus {@code grace}.
     *
     * @return how many tokens were removed
     */
    int purgeSpentTokens(Instant now, Duration grace) {
        return accounts.purgeSpentTokens(now.minus(grace));
    }

    /** Both deletions with the configured grace; logs the two counts when anything was removed. */
    void run(Instant now) {
        int sessions = purgeExpiredSessions(now);
        int tokens = purgeSpentTokens(now, properties.tokenGrace());
        if (sessions > 0 || tokens > 0) {
            LOG.info("deleted {} expired sessions and {} spent sign-in tokens", sessions, tokens);
        }
    }
}
