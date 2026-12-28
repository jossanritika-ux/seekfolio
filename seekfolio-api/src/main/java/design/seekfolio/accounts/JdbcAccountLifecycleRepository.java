package design.seekfolio.accounts;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * PostgreSQL storage for deleting, exporting and purging accounts. Every statement is one literal with
 * bound parameters ({@code SqlConstructionTest}). Not web-only: the purge runs in the crawl process, which
 * has no web server. Failures become {@link AccountException}, which carries no row content.
 */
@Repository
class JdbcAccountLifecycleRepository implements AccountLifecycleRepository {

    /** A statement with data-modifying WITH parts runs all of them, as one unit, whatever the final part reads. */
    private static final String MARK_DELETED = """
            WITH gone AS (
                UPDATE users SET deleted_at = :now WHERE id = :userId AND deleted_at IS NULL RETURNING id
            ), revoked AS (
                DELETE FROM sessions WHERE user_id = :userId
            )
            SELECT id FROM gone
            """;

    private static final String ACCOUNT = """
            SELECT u.email, u.email_verified_at, u.created_at, u.last_seen_at, u.alert_frequency, u.last_alert_at, u.alert_consent_at,
                   COALESCE((SELECT array_agg(i.provider ORDER BY i.provider) FROM user_identities i WHERE i.user_id = u.id),
                            ARRAY[]::text[]) AS methods
            FROM users u WHERE u.id = :userId AND u.deleted_at IS NULL
            """;

    private static final String ALERTED_JOBS = """
            SELECT job_id FROM alert_log WHERE user_id = :userId ORDER BY sent_at, job_id
            """;

    /** The hash is the session secret: anyone holding it is the user, so it stays in the database. */
    private static final String SESSIONS = """
            SELECT created_at, last_used_at, expires_at, user_agent FROM sessions WHERE user_id = :userId ORDER BY created_at
            """;

    /** Login links are keyed by address, not user, so they do not cascade and go here. */
    private static final String PURGE = """
            WITH doomed AS (
                SELECT id, email FROM users WHERE deleted_at IS NOT NULL AND deleted_at <= :cutoff
            ), links AS (
                DELETE FROM login_tokens WHERE email IN (SELECT email FROM doomed)
            ), removed AS (
                DELETE FROM users WHERE id IN (SELECT id FROM doomed) RETURNING id
            )
            SELECT count(*) FROM removed
            """;

    private static final String PURGE_EXPIRED_SESSIONS = "DELETE FROM sessions WHERE expires_at < :now";

    /** Tokens hold an email address and the requester's IP address, also for people with no account. */
    private static final String PURGE_SPENT_TOKENS = """
            DELETE FROM login_tokens WHERE expires_at < :cutoff OR used_at < :cutoff
            """;

    private final NamedParameterJdbcTemplate jdbc;

    JdbcAccountLifecycleRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean markDeleted(UserId user, Instant now) {
        try {
            return !jdbc.queryForList(MARK_DELETED, new MapSqlParameterSource()
                    .addValue("userId", user.value())
                    .addValue("now", Timestamp.from(now)), UUID.class).isEmpty();
        } catch (DataAccessException e) {
            throw failure("account delete failed", e);
        }
    }

    @Override
    public Optional<AccountRow> accountOf(UserId user) {
        try {
            return jdbc.query(ACCOUNT, new MapSqlParameterSource("userId", user.value()),
                    (rs, row) -> new AccountRow(rs.getString("email"), instant(rs.getTimestamp("email_verified_at")),
                            instant(rs.getTimestamp("created_at")), instant(rs.getTimestamp("last_seen_at")),
                            rs.getString("alert_frequency"), instant(rs.getTimestamp("last_alert_at")),
                            instant(rs.getTimestamp("alert_consent_at")),
                            List.of((String[]) rs.getArray("methods").getArray()))).stream().findFirst();
        } catch (DataAccessException e) {
            throw failure("account read failed", e);
        }
    }

    @Override
    public List<String> alertedJobsOf(UserId user) {
        try {
            return jdbc.queryForList(ALERTED_JOBS, new MapSqlParameterSource("userId", user.value()), String.class);
        } catch (DataAccessException e) {
            throw failure("alert history read failed", e);
        }
    }

    @Override
    public List<SessionRow> sessionsOf(UserId user) {
        try {
            return jdbc.query(SESSIONS, new MapSqlParameterSource("userId", user.value()),
                    (rs, row) -> new SessionRow(instant(rs.getTimestamp("created_at")),
                            instant(rs.getTimestamp("last_used_at")), instant(rs.getTimestamp("expires_at")),
                            rs.getString("user_agent")));
        } catch (DataAccessException e) {
            throw failure("session read failed", e);
        }
    }

    @Override
    public int purgeDeletedUpTo(Instant cutoff) {
        try {
            Integer removed = jdbc.queryForObject(PURGE, new MapSqlParameterSource("cutoff", Timestamp.from(cutoff)), Integer.class);
            return removed == null ? 0 : removed;
        } catch (DataAccessException e) {
            throw failure("account purge failed", e);
        }
    }

    @Override
    public int purgeExpiredSessions(Instant now) {
        try {
            return jdbc.update(PURGE_EXPIRED_SESSIONS, new MapSqlParameterSource("now", Timestamp.from(now)));
        } catch (DataAccessException e) {
            throw failure("expired session purge failed", e);
        }
    }

    @Override
    public int purgeSpentTokens(Instant cutoff) {
        try {
            return jdbc.update(PURGE_SPENT_TOKENS, new MapSqlParameterSource("cutoff", Timestamp.from(cutoff)));
        } catch (DataAccessException e) {
            throw failure("spent token purge failed", e);
        }
    }

    private static Instant instant(Timestamp stamp) {
        return stamp == null ? null : stamp.toInstant();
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
}
