package design.seekfolio.jobs;

import java.sql.Array;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** PostgreSQL implementation of {@link CrawlStatusRepository}: a table that can only ever hold one row. */
@Repository
public class JdbcCrawlStatusRepository implements CrawlStatusRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcCrawlStatusRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void save(CrawlStatus status) {
        try {
            jdbc.getJdbcTemplate().update("DELETE FROM crawl_status");
            jdbc.update("INSERT INTO crawl_status (fetched_at, failed_sources) VALUES (:fetchedAt, :failed)",
                    new MapSqlParameterSource()
                            .addValue("fetchedAt", status.fetchedAt().atOffset(ZoneOffset.UTC))
                            .addValue("failed", status.failedSources().toArray(String[]::new), java.sql.Types.ARRAY));
        } catch (DataAccessException e) {
            throw new JobPersistenceException("crawl status save failed");
        }
    }

    @Override
    public Optional<CrawlStatus> find() {
        List<CrawlStatus> rows = jdbc.getJdbcTemplate().query(
                "SELECT fetched_at, failed_sources FROM crawl_status", (rs, n) -> {
                    OffsetDateTime at = rs.getObject("fetched_at", OffsetDateTime.class);
                    Array failed = rs.getArray("failed_sources");
                    return new CrawlStatus(at.toInstant(), List.of((String[]) failed.getArray()));
                });
        return rows.stream().findFirst();
    }
}
