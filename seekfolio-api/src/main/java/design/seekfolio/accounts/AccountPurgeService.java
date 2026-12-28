package design.seekfolio.accounts;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Removes deleted accounts for good once they have been deleted for longer than
 * {@code seekfolio.accounts.purge-after}: the user row and, by cascade, every row of theirs. Runs after
 * each crawl ({@link PurgeListener}), once a day while the web server is up
 * ({@link CredentialCleanupScheduler} — on a host that never crawls, the only one of the two that ever
 * happens), and can be called on its own. Not web-only: the crawl process has no web server. Logs a count,
 * never an address.
 */
@Service
class AccountPurgeService {

    private static final Logger LOG = LoggerFactory.getLogger(AccountPurgeService.class);

    private final AccountLifecycleRepository accounts;
    private final AccountsProperties properties;

    AccountPurgeService(AccountLifecycleRepository accounts, AccountsProperties properties) {
        this.accounts = accounts;
        this.properties = properties;
    }

    /**
     * Hard-deletes every user deleted at or before {@code now} minus the retention period.
     *
     * @return how many users were removed
     */
    int purgeDueBefore(Instant now) {
        int removed = accounts.purgeDeletedUpTo(now.minus(properties.purgeAfter()));
        if (removed > 0) {
            LOG.info("purged {} deleted accounts", removed);
        }
        return removed;
    }
}
