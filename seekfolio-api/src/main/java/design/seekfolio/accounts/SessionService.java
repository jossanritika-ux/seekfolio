package design.seekfolio.accounts;

import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;

/**
 * Browser sessions. The cookie holds a random id; only its SHA-256 is stored, so a copy of the
 * database cannot be turned into cookies. Every call that resolves a session slides its expiry.
 */
@Service
@ConditionalOnWebApplication
class SessionService {

    private static final int MAX_USER_AGENT = 200;
    private static final String CSRF_LABEL = "seekfolio-csrf";

    private final UserRepository users;
    private final AccountsProperties properties;
    private final Clock clock;

    SessionService(UserRepository users, AccountsProperties properties, Clock clock) {
        this.users = users;
        this.properties = properties;
        this.clock = clock;
    }

    /** What to put in the cookie, and when the session ends if it is not used again. */
    record SessionCookie(String value, Instant expiresAt) {

        /** The value is the session's secret: a logger that prints the record prints none of it. */
        @Override
        public String toString() {
            return "SessionCookie[expiresAt=" + expiresAt + "]";
        }
    }

    /** Starts a session with a fresh random id (a sign-in never reuses an id the browser already had). */
    SessionCookie create(UserId user, String userAgent) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.session().lifetime());
        String value = TokenHasher.newToken();
        users.insertSession(TokenHasher.hash(value), user, now, expiresAt, truncate(userAgent));
        return new SessionCookie(value, expiresAt);
    }

    /** The user of a live session, or empty (malformed, unknown, expired, or a deleted account). */
    Optional<AuthenticatedUser> resolve(String cookieValue) {
        if (!TokenHasher.looksLikeToken(cookieValue)) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return users.touchSession(TokenHasher.hash(cookieValue), now, now.plus(properties.session().lifetime()));
    }

    void revoke(String cookieValue) {
        if (TokenHasher.looksLikeToken(cookieValue)) {
            users.deleteSession(TokenHasher.hash(cookieValue));
        }
    }

    void revokeAll(UserId user) {
        users.deleteSessionsOf(user);
    }

    /**
     * The value a page must send in {@code X-SeekFolio-CSRF}: derived from the cookie value, so only a
     * page that can read this session's answer from {@code /api/me} knows it, and not equal to anything
     * stored (the database holds {@code hash(cookie)}, this is {@code hash(label + cookie)}).
     */
    static String csrfToken(String cookieValue) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(TokenHasher.derive(CSRF_LABEL, cookieValue));
    }

    private static String truncate(String userAgent) {
        if (userAgent == null) {
            return null;
        }
        return userAgent.length() <= MAX_USER_AGENT ? userAgent : userAgent.substring(0, MAX_USER_AGENT);
    }
}
