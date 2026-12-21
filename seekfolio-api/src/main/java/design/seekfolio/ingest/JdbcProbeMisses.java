package design.seekfolio.ingest;

import java.sql.Timestamp;
import java.time.Instant;

import design.seekfolio.jobs.JobPersistenceException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** PostgreSQL implementation of {@link ProbeMisses}. */
@Repository
public class JdbcProbeMisses implements ProbeMisses {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcProbeMisses(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean missedSince(String company, Instant since) {
        try {
            return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM board_probe_miss "
                    + "WHERE company = :company AND probed_at >= :since)", new MapSqlParameterSource()
                            .addValue("company", company).addValue("since", Timestamp.from(since)), Boolean.class));
        } catch (DataAccessException e) {
            throw new JobPersistenceException("probe miss lookup failed");
        }
    }

    @Override
    public void recordMiss(String company, Instant at) {
        try {
            jdbc.update("INSERT INTO board_probe_miss (company, probed_at) VALUES (:company, :at) "
                    + "ON CONFLICT (company) DO UPDATE SET probed_at = EXCLUDED.probed_at",
                    new MapSqlParameterSource().addValue("company", company).addValue("at", Timestamp.from(at)));
        } catch (DataAccessException e) {
            throw new JobPersistenceException("probe miss save failed");
        }
    }
}
