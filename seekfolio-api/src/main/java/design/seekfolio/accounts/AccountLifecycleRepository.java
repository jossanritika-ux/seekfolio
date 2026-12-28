package design.seekfolio.accounts;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Ending an account and reading back what it holds: marking it deleted, the account row, alert history and
 * sessions for the export, and the purge. Not web-only: the purge runs in the crawl process.
 */
interface AccountLifecycleRepository {

    /**
     * The account row as the export shows it: no hashes, nothing of any other user.
     *
     * @param signInMethods the providers the user has signed in with ({@code email}, {@code google})
     */
    record AccountRow(String email, Instant emailVerifiedAt, Instant createdAt, Instant lastSeenAt,
            String alertFrequency, Instant lastAlertAt, Instant alertConsentAt, List<String> signInMethods) {
    }

    /**
     * One signed-in device as the export shows it: when the session began, when it was last used, when it
     * runs out, and the browser that opened it. The session's own hash is not part of it.
     */
    record SessionRow(Instant createdAt, Instant lastUsedAt, Instant expiresAt, String userAgent) {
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

    /** The user's sessions, oldest first; a signed-out user has none. */
    List<SessionRow> sessionsOf(UserId user);

    /**
     * Removes every user deleted at or before {@code cutoff}, with everything that references them (the
     * foreign keys cascade) and the sign-in links asked for their address.
     *
     * @return how many users were removed
     */
    int purgeDeletedUpTo(Instant cutoff);

    /**
     * Deletes every session that expired before {@code now}. Live sessions are untouched.
     *
     * @return how many sessions were removed
     */
    int purgeExpiredSessions(Instant now);

    /**
     * Deletes every sign-in token whose expiry, or whose use, is before {@code cutoff}. The send limits count
     * tokens expiring within the last hour, so a cutoff days back never changes what they see.
     *
     * @return how many tokens were removed
     */
    int purgeSpentTokens(Instant cutoff);
}
