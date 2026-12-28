package design.seekfolio.accounts;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Everything sign-in stores: users, emailed login tokens and sessions. Tokens and session ids arrive
 * here already hashed ({@link TokenHasher#hash}); the raw values never reach the database.
 */
interface UserRepository {

    /**
     * Stores a login token unless the address or the requesting client already asked for its share of
     * links since {@code since}. Count and insert are one statement, so two requests arriving together
     * cannot both take the last slot.
     *
     * @param since links whose expiry is not after this moment do not count (they were asked for before the window)
     * @return whether the token was stored; {@code false} means a limit was reached
     */
    boolean insertLoginTokenWithinLimits(UUID id, String email, byte[] tokenHash, Instant expiresAt,
            String requestedFrom, Instant since, int perAddress, int perClient);

    /**
     * Spends a login token and returns the user it signs in, creating the user on first use and
     * recording the verified address. One statement: of two simultaneous uses only one succeeds. Empty
     * when the token is unknown, used, expired, or belongs to a deleted account.
     */
    Optional<UserId> redeemLoginToken(byte[] tokenHash, Instant now);

    /**
     * The address a live, unspent login token was issued for, <strong>without</strong> spending it: a
     * read only, so the token stays usable exactly once and its expiry does not move. Empty when the
     * token is unknown, used or expired — the same answer for all three.
     */
    Optional<String> peekLoginToken(byte[] tokenHash, Instant now);

    /** The user with this address, created (verified now) if there is none; empty for a deleted account. */
    Optional<UserId> findOrCreateVerifiedUser(String email, Instant now);

    void insertSession(byte[] idHash, UserId user, Instant now, Instant expiresAt, String userAgent);

    /**
     * Marks a live session used and moves its expiry to {@code newExpiry}; empty when it is unknown,
     * expired, or its user is deleted.
     */
    Optional<AuthenticatedUser> touchSession(byte[] idHash, Instant now, Instant newExpiry);

    void deleteSession(byte[] idHash);

    void deleteSessionsOf(UserId user);

    /**
     * The user for a sign-in by {@code provider} ({@code google}) and its stable {@code subject}: the one
     * already linked to that subject, else the one registered under {@code verifiedEmail} (an email-link
     * user is linked, never duplicated), else a new one; the address is marked verified and the identity
     * recorded. Linking is by a verified address only, never by name.
     *
     * @throws AccountException when the account is being deleted
     */
    UserId linkOrCreate(String provider, String subject, String verifiedEmail);
}
