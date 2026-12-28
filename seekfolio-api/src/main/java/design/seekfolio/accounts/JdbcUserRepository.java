package design.seekfolio.accounts;

import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * PostgreSQL storage for sign-in. Every statement is one literal with bound parameters
 * ({@code SqlConstructionTest}). Failures become {@link AccountException}, which carries no row content.
 */
@Repository
@ConditionalOnWebApplication
class JdbcUserRepository implements UserRepository {

    /**
     * The window is counted from the token's expiry (the table has no creation time: a token is created
     * exactly {@code links.lifetime} before it expires, and the caller passes that moment as {@code :since}).
     */
    private static final String INSERT_TOKEN_WITHIN_LIMITS = """
            INSERT INTO login_tokens (id, email, token_hash, expires_at, requested_from)
            SELECT :id, :email, :tokenHash, :expiresAt, :requestedFrom
            WHERE (SELECT count(*) FROM login_tokens WHERE email = :email AND expires_at > :since) < :perAddress
              AND (SELECT count(*) FROM login_tokens WHERE requested_from = :requestedFrom AND expires_at > :since) < :perClient
            """;

    /**
     * Spend the token, make or find the user, make sure the email identity row exists, and answer with
     * the user unless the account is being deleted. A statement with data-modifying WITH parts runs all
     * of them whether or not the final SELECT reads them, and as one unit.
     */
    private static final String REDEEM_TOKEN = """
            WITH spent AS (
                UPDATE login_tokens SET used_at = :now
                WHERE token_hash = :tokenHash AND used_at IS NULL AND expires_at > :now
                RETURNING email
            ), person AS (
                INSERT INTO users (id, email, email_verified_at, created_at)
                SELECT :newId, email, :now, :now FROM spent
                ON CONFLICT (email) DO UPDATE SET email_verified_at = COALESCE(users.email_verified_at, EXCLUDED.email_verified_at)
                RETURNING id, email, deleted_at
            ), identity AS (
                INSERT INTO user_identities (user_id, provider, provider_subject)
                SELECT id, 'email', email FROM person WHERE deleted_at IS NULL
                ON CONFLICT (provider, provider_subject) DO NOTHING
            )
            SELECT id FROM person WHERE deleted_at IS NULL
            """;

    /**
     * A read-only look at a live, unspent token: the address it was issued for, so the confirm page can
     * name a masked form of it. A plain SELECT, so it neither marks the token used nor moves its expiry
     * — single use and the 15-minute window are untouched by looking.
     */
    private static final String PEEK_TOKEN = """
            SELECT email FROM login_tokens
            WHERE token_hash = :tokenHash AND used_at IS NULL AND expires_at > :now
            """;

    private static final String FIND_OR_CREATE_USER = """
            WITH person AS (
                INSERT INTO users (id, email, email_verified_at, created_at)
                VALUES (:newId, :email, :now, :now)
                ON CONFLICT (email) DO UPDATE SET email_verified_at = COALESCE(users.email_verified_at, EXCLUDED.email_verified_at)
                RETURNING id, email, deleted_at
            ), identity AS (
                INSERT INTO user_identities (user_id, provider, provider_subject)
                SELECT id, 'email', email FROM person WHERE deleted_at IS NULL
                ON CONFLICT (provider, provider_subject) DO NOTHING
            )
            SELECT id FROM person WHERE deleted_at IS NULL
            """;

    /**
     * The user already linked to the provider's subject, or else the one registered under the verified
     * address (made if missing, marked verified), with the identity recorded. One statement, so a
     * concurrent sign-in cannot make two users. {@code deleted_at} comes back so the caller can refuse a
     * deleted account.
     */
    private static final String LINK_OR_CREATE = """
            WITH existing AS (
                SELECT u.id, u.deleted_at FROM user_identities i JOIN users u ON u.id = i.user_id
                WHERE i.provider = :provider AND i.provider_subject = :subject
            ), person AS (
                INSERT INTO users (id, email, email_verified_at, created_at)
                SELECT :newId, :email, now(), now() WHERE NOT EXISTS (SELECT 1 FROM existing)
                ON CONFLICT (email) DO UPDATE SET email_verified_at = COALESCE(users.email_verified_at, EXCLUDED.email_verified_at)
                RETURNING id, deleted_at
            ), identity AS (
                INSERT INTO user_identities (user_id, provider, provider_subject)
                SELECT id, :provider, :subject FROM person WHERE deleted_at IS NULL
                ON CONFLICT (provider, provider_subject) DO NOTHING
            )
            SELECT id, deleted_at FROM existing UNION ALL SELECT id, deleted_at FROM person
            """;

    private static final String INSERT_SESSION = """
            INSERT INTO sessions (id_hash, user_id, created_at, last_used_at, expires_at, user_agent)
            VALUES (:idHash, :userId, :now, :now, :expiresAt, :userAgent)
            """;

    private static final String TOUCH_SESSION = """
            UPDATE sessions s SET last_used_at = :now, expires_at = :newExpiry
            FROM users u
            WHERE s.id_hash = :idHash AND s.expires_at > :now AND u.id = s.user_id AND u.deleted_at IS NULL
            RETURNING u.id, u.email, u.alert_frequency, u.alert_consent_at
            """;

    private static final String DELETE_SESSION = "DELETE FROM sessions WHERE id_hash = :idHash";

    private static final String DELETE_SESSIONS_OF = "DELETE FROM sessions WHERE user_id = :userId";

    private final NamedParameterJdbcTemplate jdbc;

    JdbcUserRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertLoginTokenWithinLimits(UUID id, String email, byte[] tokenHash, Instant expiresAt,
            String requestedFrom, Instant since, int perAddress, int perClient) {
        try {
            return jdbc.update(INSERT_TOKEN_WITHIN_LIMITS, new MapSqlParameterSource()
                    .addValue("id", id)
                    .addValue("email", email)
                    .addValue("tokenHash", tokenHash)
                    .addValue("expiresAt", utc(expiresAt))
                    .addValue("requestedFrom", requestedFrom)
                    .addValue("since", utc(since))
                    .addValue("perAddress", perAddress)
                    .addValue("perClient", perClient)) == 1;
        } catch (DataAccessException e) {
            throw failure("login token insert failed", e);
        }
    }

    @Override
    public Optional<UserId> redeemLoginToken(byte[] tokenHash, Instant now) {
        try {
            return jdbc.query(REDEEM_TOKEN, new MapSqlParameterSource()
                            .addValue("tokenHash", tokenHash)
                            .addValue("now", utc(now))
                            .addValue("newId", UUID.randomUUID()),
                    (rs, row) -> new UserId(rs.getObject("id", UUID.class))).stream().findFirst();
        } catch (DataAccessException e) {
            throw failure("login token redeem failed", e);
        }
    }

    @Override
    public Optional<String> peekLoginToken(byte[] tokenHash, Instant now) {
        try {
            return jdbc.query(PEEK_TOKEN, new MapSqlParameterSource()
                            .addValue("tokenHash", tokenHash)
                            .addValue("now", utc(now)),
                    (rs, row) -> rs.getString("email")).stream().findFirst();
        } catch (DataAccessException e) {
            throw failure("login token peek failed", e);
        }
    }

    @Override
    public Optional<UserId> findOrCreateVerifiedUser(String email, Instant now) {
        try {
            return jdbc.query(FIND_OR_CREATE_USER, new MapSqlParameterSource()
                            .addValue("email", email)
                            .addValue("now", utc(now))
                            .addValue("newId", UUID.randomUUID()),
                    (rs, row) -> new UserId(rs.getObject("id", UUID.class))).stream().findFirst();
        } catch (DataAccessException e) {
            throw failure("user lookup failed", e);
        }
    }

    @Override
    public UserId linkOrCreate(String provider, String subject, String verifiedEmail) {
        try {
            List<Optional<UserId>> rows = jdbc.query(LINK_OR_CREATE, new MapSqlParameterSource()
                            .addValue("provider", provider)
                            .addValue("subject", subject)
                            .addValue("email", verifiedEmail)
                            .addValue("newId", UUID.randomUUID()),
                    (rs, row) -> rs.getObject("deleted_at") == null
                            ? Optional.of(new UserId(rs.getObject("id", UUID.class))) : Optional.<UserId>empty());
            return rows.stream().findFirst().flatMap(row -> row)
                    .orElseThrow(() -> new AccountException("account is being deleted"));
        } catch (DataAccessException e) {
            throw failure("identity link failed", e);
        }
    }

    @Override
    public void insertSession(byte[] idHash, UserId user, Instant now, Instant expiresAt, String userAgent) {
        try {
            jdbc.update(INSERT_SESSION, new MapSqlParameterSource()
                    .addValue("idHash", idHash)
                    .addValue("userId", user.value())
                    .addValue("now", utc(now))
                    .addValue("expiresAt", utc(expiresAt))
                    .addValue("userAgent", userAgent));
        } catch (DataAccessException e) {
            throw failure("session insert failed", e);
        }
    }

    @Override
    public Optional<AuthenticatedUser> touchSession(byte[] idHash, Instant now, Instant newExpiry) {
        try {
            return jdbc.query(TOUCH_SESSION, new MapSqlParameterSource()
                            .addValue("idHash", idHash)
                            .addValue("now", utc(now))
                            .addValue("newExpiry", utc(newExpiry)),
                    (rs, row) -> new AuthenticatedUser(new UserId(rs.getObject("id", UUID.class)),
                            rs.getString("email"), rs.getString("alert_frequency"),
                            rs.getTimestamp("alert_consent_at") == null ? null : rs.getTimestamp("alert_consent_at").toInstant())).stream().findFirst();
        } catch (DataAccessException e) {
            throw failure("session lookup failed", e);
        }
    }

    @Override
    public void deleteSession(byte[] idHash) {
        try {
            jdbc.update(DELETE_SESSION, new MapSqlParameterSource("idHash", idHash));
        } catch (DataAccessException e) {
            throw failure("session delete failed", e);
        }
    }

    @Override
    public void deleteSessionsOf(UserId user) {
        try {
            jdbc.update(DELETE_SESSIONS_OF, new MapSqlParameterSource("userId", user.value()));
        } catch (DataAccessException e) {
            throw failure("session delete failed", e);
        }
    }

    /** Not chained: the driver's message can carry the failing row, which has an email address in it. */
    private static AccountException failure(String what, DataAccessException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return new AccountException(what + " sqlState=" + sql.getSQLState());
            }
        }
        return new AccountException(what);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
