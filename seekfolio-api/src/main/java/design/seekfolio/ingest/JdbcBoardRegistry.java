package design.seekfolio.ingest;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;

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

    private static final String BOARD_KEY = " WHERE provider = :provider AND token = :token";

    private final NamedParameterJdbcTemplate jdbc;
    private final int maxConsecutiveFailures;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public JdbcBoardRegistry(NamedParameterJdbcTemplate jdbc, IngestProperties properties) {
        this.jdbc = jdbc;
        this.maxConsecutiveFailures = properties.tiers().maxConsecutiveFailures();
    }

    @Override
    public void onChange(Runnable listener) {
        listeners.add(listener);
    }

    private void changed() {
        listeners.forEach(Runnable::run);
    }

    private static MapSqlParameterSource key(Board board) {
        return new MapSqlParameterSource().addValue("provider", board.provider()).addValue("token", board.token());
    }

    private static Timestamp ts(Instant at) {
        return Timestamp.from(at);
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
            int added = jdbc.update("INSERT INTO board (provider, token, company, workday_host, workday_tenant, workday_site, "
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
            if (added > 0) {
                changed();
            }
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board save failed");
        }
    }

    @Override
    public boolean addProbed(Board board) {
        try {
            int added = jdbc.update("INSERT INTO board (provider, token, company, logo_domain, status, tier, discovered_by) "
                    + "VALUES (:provider, :token, :company, :logo, 'NEW', 'COLD', 'PROBE') "
                    + "ON CONFLICT (provider, token) DO NOTHING", key(board)
                            .addValue("company", board.company())
                            .addValue("logo", board.logoDomain()));
            if (added > 0) {
                changed();
            }
            return added > 0;
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board save failed");
        }
    }

    @Override
    public boolean takedown(String company) {
        try {
            return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM board "
                    + "WHERE status = 'DO_NOT_COLLECT' AND lower(company) = lower(:company))",
                    new MapSqlParameterSource().addValue("company", company), Boolean.class));
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board lookup failed");
        }
    }

    @Override
    public Map<String, List<String>> tokensByCompany() {
        try {
            Map<String, List<String>> byCompany = new LinkedHashMap<>();
            jdbc.query("SELECT company, provider, token FROM board WHERE status <> 'DO_NOT_COLLECT' "
                    + "ORDER BY created_at, provider, token", rs -> {
                        List<String> tokens = byCompany.computeIfAbsent(rs.getString("company"), c -> new java.util.ArrayList<>());
                        if (!"workday".equals(rs.getString("provider"))) {
                            tokens.add(rs.getString("token"));
                        }
                    });
            return byCompany;
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board list failed");
        }
    }

    @Override
    public List<BoardState> schedulable() {
        try {
            return jdbc.query("SELECT " + COLUMNS + ", status, tier, last_crawled_at, last_demanded_at, "
                    + "open_jobs, countries, families FROM board WHERE status IN ('NEW', 'ACTIVE') ORDER BY created_at, provider, token",
                    (rs, row) -> new BoardState(map(rs, row), rs.getString("status"), rs.getString("tier"),
                            instant(rs, "last_crawled_at"), instant(rs, "last_demanded_at"),
                            (Integer) rs.getObject("open_jobs"), textSet(rs, "countries"), textSet(rs, "families")));
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board schedule failed");
        }
    }

    @Override
    public OptionalLong sizeCapBytes(Board board) {
        try {
            return jdbc.query("SELECT size_cap_bytes FROM board" + BOARD_KEY, key(board), (rs, row) -> {
                long v = rs.getLong(1);
                return rs.wasNull() ? OptionalLong.empty() : OptionalLong.of(v);
            }).stream().findFirst().orElse(OptionalLong.empty());
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board cap lookup failed");
        }
    }

    @Override
    public void recordSuccess(Board board, Instant at, int openJobs, Set<String> countries, Set<String> families,
            long listBytes) {
        try {
            Long previous = jdbc.query("SELECT COALESCE(avg_list_bytes, 0) FROM board" + BOARD_KEY, key(board),
                    (rs, row) -> rs.getLong(1)).stream().findFirst().orElse(null);
            long average = BoardHistory.nextAverage(previous, listBytes);
            boolean measured = average > 0;
            int updated = jdbc.update("UPDATE board SET last_crawled_at = :at, last_success_at = :at, "
                    + "consecutive_failures = 0, open_jobs = :open, "
                    + "countries = ARRAY(SELECT DISTINCT c FROM unnest(countries || :countries) AS c ORDER BY c), "
                    + "families = ARRAY(SELECT DISTINCT f FROM unnest(families || :families) AS f ORDER BY f), "
                    + "avg_list_bytes = CASE WHEN :measured THEN :average ELSE avg_list_bytes END, "
                    + "size_cap_bytes = CASE WHEN :measured THEN :cap ELSE size_cap_bytes END, "
                    + "status = CASE WHEN status = 'NEW' THEN 'ACTIVE' ELSE status END, "
                    + "tier = CASE WHEN last_demanded_at > CAST(:at AS timestamptz) - interval '14 days' THEN 'HOT' "
                    + "WHEN :open = 0 THEN 'COLD' ELSE 'WARM' END" + BOARD_KEY,
                    key(board).addValue("at", ts(at)).addValue("open", openJobs)
                            .addValue("countries", new TreeSet<>(countries).toArray(String[]::new))
                            .addValue("families", new TreeSet<>(families).toArray(String[]::new))
                            .addValue("measured", measured).addValue("average", average)
                            .addValue("cap", BoardHistory.sizeCap(average)));
            if (updated > 0) {
                changed();
            }
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board history save failed");
        }
    }

    @Override
    public void recordFailure(Board board, Instant at) {
        try {
            int updated = jdbc.update("UPDATE board SET last_crawled_at = :at, "
                    + "consecutive_failures = consecutive_failures + 1, "
                    + "status = CASE WHEN consecutive_failures + 1 >= :limit AND status IN ('NEW', 'ACTIVE') "
                    + "THEN 'DISABLED' ELSE status END" + BOARD_KEY,
                    key(board).addValue("at", ts(at)).addValue("limit", maxConsecutiveFailures));
            if (updated > 0) {
                changed();
            }
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board failure save failed");
        }
    }

    @Override
    public void markDemanded(Collection<Board> boards, Instant at) {
        try {
            for (Board board : boards) {
                jdbc.update("UPDATE board SET last_demanded_at = :at, tier = 'HOT'" + BOARD_KEY,
                        key(board).addValue("at", ts(at)));
            }
        } catch (DataAccessException e) {
            throw new JobPersistenceException("board demand save failed");
        }
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static Set<String> textSet(ResultSet rs, String column) throws SQLException {
        java.sql.Array array = rs.getArray(column);
        return array == null ? Set.of() : Set.of((String[]) array.getArray());
    }

    private static Board map(ResultSet rs, int row) throws SQLException {
        String host = rs.getString("workday_host");
        Board.Workday workday = host == null ? null
                : new Board.Workday(host, rs.getString("workday_tenant"), rs.getString("workday_site"));
        return new Board(rs.getString("provider"), rs.getString("token"), rs.getString("company"), workday,
                rs.getString("logo_domain"));
    }
}
