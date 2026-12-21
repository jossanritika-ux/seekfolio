package design.seekfolio.ingest;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import design.seekfolio.jobs.JobPersistenceException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** PostgreSQL implementation of {@link BoardRegistry}. */
@Repository
public class JdbcBoardRegistry implements BoardRegistry {

    private static final String COLUMNS = "provider, token, company, workday_host, workday_tenant, workday_site, logo_domain";

    private static final RowMapper<Board> BOARD = JdbcBoardRegistry::map;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcBoardRegistry(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Board> activeBoards() {
        try {
            return jdbc.query("SELECT " + COLUMNS + " FROM board WHERE status = 'ACTIVE' "
                    + "ORDER BY created_at, provider, token", BOARD);
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board list failed");
        }
    }

    @Override
    public Optional<Board> find(String provider, String token) {
        try {
            return jdbc.query("SELECT " + COLUMNS + " FROM board WHERE provider = :provider AND token = :token",
                    new MapSqlParameterSource().addValue("provider", provider).addValue("token", token), BOARD)
                    .stream().findFirst();
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board lookup failed");
        }
    }

    @Override
    public void upsertNew(Board board, String discoveredBy) {
        Board.Workday w = board.workday();
        try {
            jdbc.update("INSERT INTO board (provider, token, company, workday_host, workday_tenant, workday_site, "
                    + "logo_domain, discovered_by) VALUES (:provider, :token, :company, :host, :tenant, :site, "
                    + ":logo, :by) ON CONFLICT (provider, token) DO NOTHING", new MapSqlParameterSource()
                            .addValue("provider", board.provider())
                            .addValue("token", board.token())
                            .addValue("company", board.company())
                            .addValue("host", w == null ? null : w.host())
                            .addValue("tenant", w == null ? null : w.tenant())
                            .addValue("site", w == null ? null : w.site())
                            .addValue("logo", board.logoDomain())
                            .addValue("by", discoveredBy));
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board save failed");
        }
    }

    private static Board map(ResultSet rs, int row) throws SQLException {
        String host = rs.getString("workday_host");
        Board.Workday workday = host == null ? null
                : new Board.Workday(host, rs.getString("workday_tenant"), rs.getString("workday_site"));
        return new Board(rs.getString("provider"), rs.getString("token"), rs.getString("company"), workday,
                rs.getString("logo_domain"));
    }
}
