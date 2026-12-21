package design.seekfolio.accounts;

import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.accounts.SavedSearch.Filters;
import design.seekfolio.shared.JacksonConfig;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * PostgreSQL storage for saved searches and the alert frequency. Every statement is one literal with
 * bound parameters ({@code SqlConstructionTest}) and every statement about a search carries
 * {@code user_id = :userId}. Not web-only: the alert run in a crawl process reads the searches too.
 * Failures become {@link AccountException}, which carries no row content.
 */
@Repository
class JdbcSearchRepository implements SearchRepository {

    private static final String SEARCHES = """
            SELECT id, name, filters::text AS filters, created_at
            FROM saved_searches WHERE user_id = :userId ORDER BY created_at, id
            """;

    private static final String LOCK_USER = "SELECT id FROM users WHERE id = :userId FOR NO KEY UPDATE";

    private static final String COUNT_SEARCHES = "SELECT count(*) FROM saved_searches WHERE user_id = :userId";

    private static final String INSERT_SEARCH = """
            INSERT INTO saved_searches (id, user_id, name, filters, created_at)
            VALUES (:id, :userId, :name, CAST(:filters AS jsonb), :now)
            """;

    private static final String DELETE_SEARCH = "DELETE FROM saved_searches WHERE id = :id AND user_id = :userId";

    private static final String SET_FREQUENCY = """
            UPDATE users SET alert_frequency = :frequency,
                alert_consent_at = CASE WHEN :frequency <> 'OFF' THEN now() ELSE alert_consent_at END
            WHERE id = :userId AND deleted_at IS NULL
            """;

    private final ObjectMapper mapper = JacksonConfig.hardenedMapper();

    private final RowMapper<SavedSearch> search = (rs, row) -> {
        try {
            return new SavedSearch(rs.getObject("id", UUID.class), rs.getString("name"),
                    Filters.fromJson(mapper.readTree(rs.getString("filters"))),
                    rs.getObject("created_at", OffsetDateTime.class).toInstant());
        } catch (IOException e) {
            // Not chained: the text is the user's own.
            throw new AccountException("saved search could not be read");
        }
    };

    private final NamedParameterJdbcTemplate jdbc;

    JdbcSearchRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<SavedSearch> searchesOf(UserId user) {
        try {
            return jdbc.query(SEARCHES, user(user), search);
        } catch (DataAccessException e) {
            throw failure("saved searches read failed", e);
        }
    }

    @Override
    @Transactional
    public Optional<SavedSearch> addWithinLimit(UserId user, UUID id, String name, Filters filters, Instant now, int max) {
        try {
            jdbc.query(LOCK_USER, user(user), (rs, row) -> rs.getObject("id", UUID.class));
            Integer count = jdbc.queryForObject(COUNT_SEARCHES, user(user), Integer.class);
            if (count != null && count >= max) {
                return Optional.empty();
            }
            jdbc.update(INSERT_SEARCH, user(user).addValue("id", id).addValue("name", name)
                    .addValue("filters", mapper.writeValueAsString(filters.toJson())).addValue("now", utc(now)));
            return Optional.of(new SavedSearch(id, name, filters, now));
        } catch (DataAccessException e) {
            throw failure("saved search write failed", e);
        } catch (IOException e) {
            throw new AccountException("saved search could not be written");
        }
    }

    @Override
    public boolean delete(UserId user, UUID id) {
        try {
            return jdbc.update(DELETE_SEARCH, user(user).addValue("id", id)) == 1;
        } catch (DataAccessException e) {
            throw failure("saved search delete failed", e);
        }
    }

    @Override
    public boolean setAlertFrequency(UserId user, String frequency) {
        try {
            return jdbc.update(SET_FREQUENCY, user(user).addValue("frequency", frequency)) == 1;
        } catch (DataAccessException e) {
            throw failure("alert frequency write failed", e);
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
