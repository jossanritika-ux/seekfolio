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
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * PostgreSQL storage for per-user state. Every statement is one literal with bound parameters
 * ({@code SqlConstructionTest}) and every one carries {@code user_id = :userId}: the id of the
 * signed-in user is the only way into a row, so another user's row is never found, changed or removed.
 * Failures become {@link AccountException}, which carries no row content.
 */
@Repository
@ConditionalOnWebApplication
class JdbcStateRepository implements StateRepository {

    private static final String LOCK_USER = "SELECT id FROM users WHERE id = :userId FOR NO KEY UPDATE";

    private static final String FIND_PROFILE = "SELECT data::text FROM profiles WHERE user_id = :userId";

    private static final String UPSERT_PROFILE = """
            INSERT INTO profiles (user_id, data, updated_at) VALUES (:userId, CAST(:data AS jsonb), :now)
            ON CONFLICT (user_id) DO UPDATE SET data = EXCLUDED.data, updated_at = EXCLUDED.updated_at
            """;

    private static final String FIND_RESUME = "SELECT data::text AS data, updated_at FROM resumes WHERE user_id = :userId";

    private static final String UPSERT_RESUME = """
            INSERT INTO resumes (user_id, data, updated_at) VALUES (:userId, CAST(:data AS jsonb), :now)
            ON CONFLICT (user_id) DO UPDATE SET data = EXCLUDED.data, updated_at = EXCLUDED.updated_at
            """;

    private static final String DELETE_RESUME = "DELETE FROM resumes WHERE user_id = :userId";

    private static final String CONSENTS = """
            SELECT purpose, policy_version, granted_at, withdrawn_at FROM consents WHERE user_id = :userId ORDER BY purpose
            """;

    private static final String ACTIVE_CONSENT = """
            SELECT count(*) FROM consents WHERE user_id = :userId AND purpose = :purpose AND withdrawn_at IS NULL
            """;

    private static final String GRANT_CONSENT = """
            INSERT INTO consents (user_id, purpose, policy_version, granted_at, withdrawn_at)
            VALUES (:userId, :purpose, :policyVersion, :now, NULL)
            ON CONFLICT (user_id, purpose) DO UPDATE SET policy_version = EXCLUDED.policy_version,
                granted_at = EXCLUDED.granted_at, withdrawn_at = NULL
            """;

    private static final String WITHDRAW_CONSENT = """
            UPDATE consents SET withdrawn_at = :now WHERE user_id = :userId AND purpose = :purpose AND withdrawn_at IS NULL
            """;

    private static final String FIND_FIT_RULES = "SELECT version, data::text AS data, confirmed FROM fit_rules WHERE user_id = :userId";

    private static final String UPSERT_FIT_RULES = """
            INSERT INTO fit_rules (user_id, version, data, confirmed, updated_at)
            VALUES (:userId, :version, CAST(:data AS jsonb), COALESCE(:confirmed, false), :now)
            ON CONFLICT (user_id) DO UPDATE SET version = EXCLUDED.version, data = EXCLUDED.data,
                confirmed = COALESCE(:confirmed, fit_rules.confirmed), updated_at = EXCLUDED.updated_at
            """;

    private static final String SAVED_JOBS = "SELECT job_id FROM saved_jobs WHERE user_id = :userId ORDER BY saved_at DESC, job_id";

    private static final String COUNT_SAVED = "SELECT count(*) FROM saved_jobs WHERE user_id = :userId";

    private static final String SAVE_JOB = """
            INSERT INTO saved_jobs (user_id, job_id, saved_at) VALUES (:userId, :jobId, :now)
            ON CONFLICT (user_id, job_id) DO NOTHING
            """;

    private static final String UNSAVE_JOB = "DELETE FROM saved_jobs WHERE user_id = :userId AND job_id = :jobId";

    private static final String APPLICATIONS = """
            SELECT id, job_id, status, timeline::text AS timeline, created_at, updated_at
            FROM applications WHERE user_id = :userId ORDER BY created_at, id
            """;

    private static final String COUNT_APPLICATIONS = "SELECT count(*) FROM applications WHERE user_id = :userId";

    private static final String INSERT_APPLICATION = """
            INSERT INTO applications (id, user_id, job_id, status, timeline, created_at, updated_at)
            VALUES (:id, :userId, :jobId, :status, CAST(:timeline AS jsonb), :now, :now)
            """;

    private static final String UPDATE_APPLICATION = """
            UPDATE applications SET status = :status, timeline = COALESCE(CAST(:timeline AS jsonb), timeline), updated_at = :now
            WHERE id = :id AND user_id = :userId
            RETURNING id, job_id, status, timeline::text AS timeline, created_at, updated_at
            """;

    private static final String DELETE_APPLICATION = "DELETE FROM applications WHERE id = :id AND user_id = :userId";

    private static final RowMapper<StoredApplication> APPLICATION = (rs, row) -> new StoredApplication(
            rs.getObject("id", UUID.class), rs.getString("job_id"), rs.getString("status"), rs.getString("timeline"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getObject("updated_at", OffsetDateTime.class).toInstant());

    private final NamedParameterJdbcTemplate jdbc;

    JdbcStateRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void lockUser(UserId user) {
        try {
            jdbc.query(LOCK_USER, user(user), (rs, row) -> rs.getObject("id", UUID.class));
        } catch (DataAccessException e) {
            throw failure("user lock failed", e);
        }
    }

    @Override
    public Optional<String> findProfile(UserId user) {
        try {
            return jdbc.query(FIND_PROFILE, user(user), (rs, row) -> rs.getString(1)).stream().findFirst();
        } catch (DataAccessException e) {
            throw failure("profile read failed", e);
        }
    }

    @Override
    public void upsertProfile(UserId user, String json, Instant now) {
        try {
            jdbc.update(UPSERT_PROFILE, user(user).addValue("data", json).addValue("now", utc(now)));
        } catch (DataAccessException e) {
            throw failure("profile write failed", e);
        }
    }

    @Override
    public Optional<StoredResume> findResume(UserId user) {
        try {
            return jdbc.query(FIND_RESUME, user(user), (rs, row) -> new StoredResume(rs.getString("data"),
                    rs.getObject("updated_at", OffsetDateTime.class).toInstant())).stream().findFirst();
        } catch (DataAccessException e) {
            throw failure("resume read failed", e);
        }
    }

    @Override
    public void upsertResume(UserId user, String json, Instant now) {
        try {
            jdbc.update(UPSERT_RESUME, user(user).addValue("data", json).addValue("now", utc(now)));
        } catch (DataAccessException e) {
            throw failure("resume write failed", e);
        }
    }

    @Override
    public void deleteResume(UserId user) {
        try {
            jdbc.update(DELETE_RESUME, user(user));
        } catch (DataAccessException e) {
            throw failure("resume delete failed", e);
        }
    }

    @Override
    public List<Consent> consents(UserId user) {
        try {
            return jdbc.query(CONSENTS, user(user), (rs, row) -> new Consent(rs.getString("purpose"),
                    rs.getString("policy_version"), rs.getObject("granted_at", OffsetDateTime.class).toInstant(),
                    rs.getObject("withdrawn_at", OffsetDateTime.class) == null ? null
                            : rs.getObject("withdrawn_at", OffsetDateTime.class).toInstant()));
        } catch (DataAccessException e) {
            throw failure("consents read failed", e);
        }
    }

    @Override
    public boolean hasActiveConsent(UserId user, String purpose) {
        try {
            return jdbc.queryForObject(ACTIVE_CONSENT, user(user).addValue("purpose", purpose), Integer.class) > 0;
        } catch (DataAccessException e) {
            throw failure("consent read failed", e);
        }
    }

    @Override
    public void grantConsent(UserId user, String purpose, String policyVersion, Instant now) {
        try {
            jdbc.update(GRANT_CONSENT, user(user).addValue("purpose", purpose)
                    .addValue("policyVersion", policyVersion).addValue("now", utc(now)));
        } catch (DataAccessException e) {
            throw failure("consent write failed", e);
        }
    }

    @Override
    public void withdrawConsent(UserId user, String purpose, Instant now) {
        try {
            jdbc.update(WITHDRAW_CONSENT, user(user).addValue("purpose", purpose).addValue("now", utc(now)));
        } catch (DataAccessException e) {
            throw failure("consent write failed", e);
        }
    }

    @Override
    public Optional<FitRules> findFitRules(UserId user) {
        try {
            return jdbc.query(FIND_FIT_RULES, user(user),
                    (rs, row) -> new FitRules(rs.getInt("version"), rs.getString("data"), rs.getBoolean("confirmed"))).stream().findFirst();
        } catch (DataAccessException e) {
            throw failure("fit rules read failed", e);
        }
    }

    @Override
    public void upsertFitRules(UserId user, int version, String json, Boolean confirmed, Instant now) {
        try {
            jdbc.update(UPSERT_FIT_RULES, user(user).addValue("version", version).addValue("data", json)
                    .addValue("confirmed", confirmed, java.sql.Types.BOOLEAN).addValue("now", utc(now)));
        } catch (DataAccessException e) {
            throw failure("fit rules write failed", e);
        }
    }

    @Override
    public List<String> savedJobs(UserId user) {
        try {
            return jdbc.query(SAVED_JOBS, user(user), (rs, row) -> rs.getString("job_id"));
        } catch (DataAccessException e) {
            throw failure("saved jobs read failed", e);
        }
    }

    @Override
    public int countSaved(UserId user) {
        try {
            return jdbc.queryForObject(COUNT_SAVED, user(user), Integer.class);
        } catch (DataAccessException e) {
            throw failure("saved jobs count failed", e);
        }
    }

    @Override
    public boolean saveJob(UserId user, String jobId, Instant now) {
        try {
            return jdbc.update(SAVE_JOB, user(user).addValue("jobId", jobId).addValue("now", utc(now))) == 1;
        } catch (DataAccessException e) {
            throw failure("saved job write failed", e);
        }
    }

    @Override
    public boolean unsaveJob(UserId user, String jobId) {
        try {
            return jdbc.update(UNSAVE_JOB, user(user).addValue("jobId", jobId)) == 1;
        } catch (DataAccessException e) {
            throw failure("saved job delete failed", e);
        }
    }

    @Override
    public List<StoredApplication> applications(UserId user) {
        try {
            return jdbc.query(APPLICATIONS, user(user), APPLICATION);
        } catch (DataAccessException e) {
            throw failure("applications read failed", e);
        }
    }

    @Override
    public int countApplications(UserId user) {
        try {
            return jdbc.queryForObject(COUNT_APPLICATIONS, user(user), Integer.class);
        } catch (DataAccessException e) {
            throw failure("applications count failed", e);
        }
    }

    @Override
    public void insertApplication(UserId user, UUID id, String jobId, String status, String timelineJson, Instant now) {
        try {
            jdbc.update(INSERT_APPLICATION, user(user).addValue("id", id).addValue("jobId", jobId)
                    .addValue("status", status).addValue("timeline", timelineJson).addValue("now", utc(now)));
        } catch (DataAccessException e) {
            throw failure("application write failed", e);
        }
    }

    @Override
    public Optional<StoredApplication> updateApplication(UserId user, UUID id, String status, String timelineJson,
            Instant now) {
        try {
            return jdbc.query(UPDATE_APPLICATION, user(user).addValue("id", id).addValue("status", status)
                    .addValue("timeline", timelineJson).addValue("now", utc(now)), APPLICATION).stream().findFirst();
        } catch (DataAccessException e) {
            throw failure("application write failed", e);
        }
    }

    @Override
    public boolean deleteApplication(UserId user, UUID id) {
        try {
            return jdbc.update(DELETE_APPLICATION, user(user).addValue("id", id)) == 1;
        } catch (DataAccessException e) {
            throw failure("application delete failed", e);
        }
    }

    private static MapSqlParameterSource user(UserId user) {
        return new MapSqlParameterSource("userId", user.value());
    }

    /** Not chained: the driver's message can carry the failing row, which holds the user's own content. */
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
