package design.seekfolio.jobs;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** PostgreSQL implementation of {@link CrawlSuccessRepository}. */
@Repository
public class JdbcCrawlSuccessRepository implements CrawlSuccessRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcCrawlSuccessRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void record(String source, Instant crawledAt, int keep) {
        try {
            jdbc.update("INSERT INTO crawl_board_success (source, crawled_at) VALUES (:source, :at) "
                    + "ON CONFLICT DO NOTHING", new MapSqlParameterSource()
                            .addValue("source", source)
                            .addValue("at", crawledAt.atOffset(ZoneOffset.UTC)));
            jdbc.update("DELETE FROM crawl_board_success WHERE source = :source AND crawled_at NOT IN ("
                    + "SELECT crawled_at FROM crawl_board_success WHERE source = :source "
                    + "ORDER BY crawled_at DESC LIMIT :keep)", new MapSqlParameterSource()
                            .addValue("source", source)
                            .addValue("keep", keep));
        } catch (DataAccessException e) {
            throw new JobPersistenceException("crawl success save failed");
        }
    }

    @Override
    public List<Instant> latest(String source, int limit) {
        try {
            return jdbc.query("SELECT crawled_at FROM crawl_board_success WHERE source = :source "
                    + "ORDER BY crawled_at DESC LIMIT :limit",
                    new MapSqlParameterSource().addValue("source", source).addValue("limit", limit),
                    (rs, n) -> rs.getObject("crawled_at", Timestamp.class).toInstant());
        } catch (DataAccessException e) {
            throw new JobPersistenceException("crawl success lookup failed");
        }
    }
}
