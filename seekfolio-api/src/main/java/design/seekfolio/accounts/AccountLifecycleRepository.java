package design.seekfolio.accounts;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Ending an account and reading back what it holds: marking it deleted, the account row and alert history
 * for the export, and the purge. Not web-only: the purge runs in the crawl process.
 */
interface AccountLifecycleRepository {

    /**
     * The account row as the export shows it: no hashes, nothing of any other user.
     *
     * @param signInMethods the providers the user has signed in with ({@code email}, {@code google})
     */
    record AccountRow(String email, Instant emailVerifiedAt, Instant createdAt, Instant lastSeenAt,
            String alertFrequency, Instant lastAlertAt, List<String> signInMethods) {
    }

    /**
     * Marks the account deleted and ends every session of it, as one statement.
     *
     * @return whether the user was live ({@code false}: unknown or already deleted)
     */
    boolean markDeleted(UserId user, Instant now);

    /** The live user's account row; empty for an unknown or deleted user. */
    Optional<AccountRow> accountOf(UserId user);

    /** The ids of the jobs already mailed to the user, oldest alert first. */
    List<String> alertedJobsOf(UserId user);

    /**
     * Removes every user deleted at or before {@code cutoff}, with everything that references them (the
     * foreign keys cascade) and the sign-in links asked for their address.
     *
     * @return how many users were removed
     */
    int purgeDeletedUpTo(Instant cutoff);
}
