package design.seekfolio.accounts;

import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * PostgreSQL storage for the alert run. Every statement is one literal with bound parameters
 * ({@code SqlConstructionTest}). Not web-only: the run happens in the crawl process, which has no web
 * server. Failures become {@link AccountException}, which carries no row content.
 */
@Repository
class JdbcAlertRepository implements AlertRepository {

    private static final String RECIPIENTS = """
            SELECT u.id, u.email, u.alert_frequency, u.last_alert_at, u.alert_consent_at
            FROM users u
            WHERE u.deleted_at IS NULL AND u.alert_frequency <> 'OFF' AND u.alert_consent_at IS NOT NULL
              AND EXISTS (SELECT 1 FROM saved_searches s WHERE s.user_id = u.id)
            ORDER BY u.created_at, u.id
            """;

    private static final String ALREADY_ALERTED = """
            SELECT job_id FROM alert_log WHERE user_id = :userId AND job_id IN (:jobIds)
            """;

    private static final String LOG_SENT = """
            INSERT INTO alert_log (user_id, job_id, sent_at) VALUES (:userId, :jobId, :sentAt)
            ON CONFLICT (user_id, job_id) DO NOTHING
            """;

    private static final String MOVE_LAST_ALERT = """
            UPDATE users SET last_alert_at = :alertedAt WHERE id = :userId
            """;

    private static final int SLICE = 1_000;

    private final NamedParameterJdbcTemplate jdbc;

    JdbcAlertRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Recipient> recipients() {
        try {
            return jdbc.query(RECIPIENTS, (rs, row) -> {
                OffsetDateTime last = rs.getObject("last_alert_at", OffsetDateTime.class);
                OffsetDateTime consent = rs.getObject("alert_consent_at", OffsetDateTime.class);
                return new Recipient(new UserId(rs.getObject("id", UUID.class)), rs.getString("email"),
                        rs.getString("alert_frequency"), last == null ? null : last.toInstant(),
                        consent == null ? null : consent.toInstant());
            });
        } catch (DataAccessException e) {
            throw failure("alert recipients read failed", e);
        }
    }

    @Override
    public Set<String> alreadyAlerted(UserId user, Collection<String> jobIds) {
        if (jobIds.isEmpty()) {
            return Set.of();
        }
        try {
            // In slices: one statement may carry only so many bound values, and a long outage brings thousands of jobs.
            Set<String> found = new HashSet<>();
            List<String> ids = List.copyOf(jobIds);
            for (int from = 0; from < ids.size(); from += SLICE) {
                found.addAll(jdbc.query(ALREADY_ALERTED,
                        new MapSqlParameterSource("userId", user.value())
                                .addValue("jobIds", ids.subList(from, Math.min(ids.size(), from + SLICE))),
                        (rs, row) -> rs.getString("job_id")));
            }
            return found;
        } catch (DataAccessException e) {
            throw failure("alert log read failed", e);
        }
    }

    @Override
    @Transactional
    public void recordSent(UserId user, Collection<String> jobIds, Instant sentAt, Instant alertedAt) {
        try {
            MapSqlParameterSource[] rows = jobIds.stream()
                    .map(id -> new MapSqlParameterSource("userId", user.value()).addValue("jobId", id)
                            .addValue("sentAt", utc(sentAt)))
                    .toArray(MapSqlParameterSource[]::new);
            jdbc.batchUpdate(LOG_SENT, rows);
            jdbc.update(MOVE_LAST_ALERT, new MapSqlParameterSource("userId", user.value()).addValue("alertedAt", utc(alertedAt)));
        } catch (DataAccessException e) {
            throw failure("alert log write failed", e);
        }
    }

    /** Not chained: the driver's message can carry the failing row, which holds the user's address. */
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
