package design.seekfolio.accounts;

import java.time.Duration;
import java.time.Instant;

import design.seekfolio.shared.CrawlRequests;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Deletes what sign-in no longer needs: sessions past their expiry, and sign-in tokens (an email address
 * and the requester's IP address, also for people with no account) once they have been expired or used for
 * longer than {@code seekfolio.accounts.cleanup.token-grace}, and emergency crawl requests (the titles and places
 * a user asked for) 30 days after they finished. Runs after each crawl
 * ({@link CredentialCleanupListener}) and daily in serve mode ({@link CredentialCleanupScheduler}). Not
 * web-only: the crawl process has no web server. Logs counts, never a value.
 */
@Service
class CredentialCleanupService {

    private static final Logger LOG = LoggerFactory.getLogger(CredentialCleanupService.class);

    private final AccountLifecycleRepository accounts;
    private final CleanupProperties properties;
    private final CrawlRequests crawlRequests;

    CredentialCleanupService(AccountLifecycleRepository accounts, CleanupProperties properties,
            CrawlRequests crawlRequests) {
        this.accounts = accounts;
        this.properties = properties;
        this.crawlRequests = crawlRequests;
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

    /**
     * Deletes the emergency crawl requests that finished before {@code now} minus {@code retention}, with
     * their board rows.
     *
     * @return how many requests were removed
     */
    int purgeFinishedRequests(Instant now, Duration retention) {
        return crawlRequests.purgeFinishedBefore(now.minus(retention));
    }

    /** All three deletions with the configured periods; logs the counts when anything was removed. */
    void run(Instant now) {
        int sessions = purgeExpiredSessions(now);
        int tokens = purgeSpentTokens(now, properties.tokenGrace());
        int requests = purgeFinishedRequests(now, properties.requestRetention());
        if (sessions > 0 || tokens > 0 || requests > 0) {
            LOG.info("deleted {} expired sessions, {} spent sign-in tokens and {} finished crawl requests", sessions, tokens,
                    requests);
        }
    }
}
