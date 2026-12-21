package design.seekfolio.ingest;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.jobs.JobPersistenceException;
import design.seekfolio.shared.CrawlRequests;
import design.seekfolio.shared.EmergencyFetch.BoardOutcome;
import design.seekfolio.shared.EmergencyFetch.Place;
import design.seekfolio.shared.JacksonConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The request queue over PostgreSQL ({@code crawl_request}, {@code crawl_request_board}). The serving API
 * only {@link #enqueue enqueues} and reads; the worker claims and records. A request is not queued when the
 * user already has 3 in 24 hours (the per-user cap), or when their latest request was for the same titles and
 * places and is still waiting or running or ended less than 24 hours ago ({@link Status#blocksRepeat}); the
 * partial unique index allows one open request per user. A request still waiting for different titles or places
 * is superseded by the new one (ended as {@code FAILED}, in the same transaction); a running one is left to
 * finish. A request that is not queued is dropped quietly: the
 * user is not told, and the log holds a count only, never a title or a place.
 */
@Repository
public class JdbcCrawlRequests implements CrawlRequests {

    private static final Logger LOG = LoggerFactory.getLogger(JdbcCrawlRequests.class);

    private static final String ENQUEUE = "INSERT INTO crawl_request (id, user_id, titles, places, fingerprint, status, created_at) "
            + "SELECT :id, :user, CAST(:titles AS jsonb), CAST(:places AS jsonb), :fingerprint, 'QUEUED', :now "
            + "WHERE (SELECT count(*) FROM crawl_request WHERE user_id = :user AND created_at > :dayAgo) < :perDay "
            + "AND NOT EXISTS (SELECT 1 FROM (SELECT fingerprint, status, finished_at FROM crawl_request "
            + "WHERE user_id = :user ORDER BY created_at DESC LIMIT 1) latest "
            + "WHERE latest.fingerprint = :fingerprint AND (latest.status IN ('QUEUED', 'RUNNING') "
            + "OR latest.finished_at > :dayAgo)) "
            + "ON CONFLICT (user_id) WHERE status IN ('QUEUED', 'RUNNING') DO NOTHING";
    // A request still waiting (never RUNNING) for something else is ended as FAILED, so the new demand can take its
    // place; the row stays and counts towards the daily cap.
    private static final String SUPERSEDE = "UPDATE crawl_request SET status = 'FAILED', finished_at = :now "
            + "WHERE user_id = :user AND status = 'QUEUED' AND fingerprint <> :fingerprint "
            + "AND (SELECT count(*) FROM crawl_request WHERE user_id = :user AND created_at > :dayAgo) < :perDay";
    private static final String LATEST = "SELECT id, fingerprint, status, boards_planned, boards_done, finished_at "
            + "FROM crawl_request WHERE user_id = :user ORDER BY created_at DESC LIMIT 1";
    private static final String BOARDS = "SELECT company, logo_domain, jobs_found FROM crawl_request_board "
            + "WHERE request_id = :id AND ok ORDER BY finished_at, board_id";
    private static final String CLAIM = "UPDATE crawl_request SET status = 'RUNNING', started_at = :now WHERE id = ("
            + "SELECT id FROM crawl_request WHERE status = 'QUEUED' ORDER BY created_at, id LIMIT 1 "
            + "FOR UPDATE SKIP LOCKED) RETURNING id, titles, places";
    private static final String PLANNED = "UPDATE crawl_request SET boards_planned = :planned WHERE id = :id";
    private static final String BOARD_DONE = "WITH added AS (INSERT INTO crawl_request_board "
            + "(request_id, board_id, company, logo_domain, ok, skipped, jobs_found, finished_at) "
            + "VALUES (:id, :board, :company, :logo, :ok, :skipped, :jobs, :now) ON CONFLICT DO NOTHING RETURNING 1) "
            + "UPDATE crawl_request SET boards_done = boards_done + 1, jobs_added = jobs_added + :jobs "
            + "WHERE id = :id AND EXISTS (SELECT 1 FROM added)";
    private static final String FINISH = "UPDATE crawl_request SET status = :status, finished_at = :now "
            + "WHERE id = :id AND status = 'RUNNING'";
    private static final String FAIL_STALE = "UPDATE crawl_request SET status = 'FAILED', finished_at = :now "
            + "WHERE status = 'RUNNING' AND started_at < :startedBefore";
    private static final String FETCHED_SINCE = "SELECT count(*) FROM crawl_request_board WHERE NOT skipped AND finished_at > :since";
    private static final String PURGE = "DELETE FROM crawl_request WHERE finished_at < :cutoff";

    private static final TypeReference<Set<String>> TITLES = new TypeReference<>() {
    };
    private static final TypeReference<List<Place>> PLACES = new TypeReference<>() {
    };

    /** A request the worker took: what it is for. */
    public record Claimed(UUID id, Demand demand) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final EmergencyProperties properties;
    private final Clock clock;
    private final ObjectMapper mapper = JacksonConfig.hardenedMapper();

    public JdbcCrawlRequests(NamedParameterJdbcTemplate jdbc, EmergencyProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void enqueue(UUID userId, Demand demand) {
        if (!properties.enabled()) {
            LOG.info("crawl request dropped: emergency crawl is off");
            return;
        }
        Instant now = clock.instant();
        try {
            MapSqlParameterSource args = new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID()).addValue("user", userId)
                    .addValue("titles", mapper.writeValueAsString(demand.titles().stream().sorted().toList()))
                    .addValue("places", mapper.writeValueAsString(demand.places()))
                    .addValue("fingerprint", demand.fingerprint()).addValue("now", ts(now))
                    .addValue("dayAgo", ts(now.minus(Status.REPEAT_AFTER))).addValue("perDay", properties.perUserPerDay());
            int superseded = jdbc.update(SUPERSEDE, args);
            int queued = jdbc.update(ENQUEUE, args);
            if (superseded == 1 && queued == 0) {
                // Cannot happen with the cap checked in both statements; do not lose the old request if it does.
                throw new IllegalStateException("superseded request without a replacement");
            }
            LOG.info("crawl request {}", queued == 1 ? (superseded == 1 ? "queued, replacing a waiting one" : "queued") : "dropped: a repeat, still open, or over the daily cap");
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("crawl request could not be written", e);
        } catch (DataAccessException e) {
            throw new JobPersistenceException("crawl request failed");
        }
    }

    @Override
    public Optional<Status> statusOf(UUID userId) {
        return latest(userId).map(row -> new Status(row.fingerprint(), row.state(), row.finishedAt()));
    }

    @Override
    public Optional<Progress> progressOf(UUID userId) {
        return latest(userId).map(row -> new Progress(row.state(), row.planned(), row.done(),
                read(() -> jdbc.query(BOARDS, new MapSqlParameterSource("id", row.id()),
                        (rs, n) -> new BoardProgress(rs.getString("company"), rs.getString("logo_domain"),
                                rs.getInt("jobs_found"))))));
    }

    @Override
    public int purgeFinishedBefore(Instant cutoff) {
        return read(() -> jdbc.update(PURGE, new MapSqlParameterSource("cutoff", ts(cutoff))));
    }

    private record Latest(UUID id, String fingerprint, State state, int planned, int done, Instant finishedAt) {
    }

    private Optional<Latest> latest(UUID userId) {
        List<Latest> rows = read(() -> jdbc.query(LATEST, new MapSqlParameterSource("user", userId), (rs, n) -> {
            Timestamp finished = rs.getTimestamp("finished_at");
            return new Latest(rs.getObject("id", UUID.class), rs.getString("fingerprint"),
                    State.valueOf(rs.getString("status")), rs.getInt("boards_planned"), rs.getInt("boards_done"),
                    finished == null ? null : finished.toInstant());
        }));
        return rows.stream().findFirst();
    }

    /** Takes the oldest waiting request, marking it running; empty when none waits. Two workers never get the same one. */
    public Optional<Claimed> claimNext(Instant now) {
        List<Claimed> claimed = read(() -> jdbc.query(CLAIM, new MapSqlParameterSource("now", ts(now)), (rs, n) -> {
            try {
                return new Claimed(rs.getObject("id", UUID.class),
                        new Demand(mapper.readValue(rs.getString("titles"), TITLES),
                                mapper.readValue(rs.getString("places"), PLACES)));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("crawl request unreadable", e);
            }
        }));
        return claimed.stream().findFirst();
    }

    /** Notes how many boards the request will come to. */
    public void planned(UUID id, int boards) {
        read(() -> jdbc.update(PLANNED, new MapSqlParameterSource("id", id).addValue("planned", boards)));
    }

    /** Records what happened to one board and counts it towards the request; a board already recorded is not counted twice. */
    public void boardDone(UUID id, BoardOutcome outcome, Instant at) {
        read(() -> jdbc.update(BOARD_DONE, new MapSqlParameterSource("id", id).addValue("board", outcome.boardId())
                .addValue("company", outcome.company()).addValue("logo", outcome.logoDomain())
                .addValue("ok", outcome.ok()).addValue("skipped", outcome.skipped())
                .addValue("jobs", outcome.jobsFound()).addValue("now", ts(at))));
    }

    /** Ends a running request as {@code DONE} or {@code FAILED}. */
    public void finish(UUID id, State state, Instant at) {
        read(() -> jdbc.update(FINISH, new MapSqlParameterSource("id", id).addValue("status", state.name())
                .addValue("now", ts(at))));
    }

    /** Fails the requests running since before {@code startedBefore}, left by a worker that died; returns how many. */
    public int failStale(Instant startedBefore, Instant now) {
        return read(() -> jdbc.update(FAIL_STALE, new MapSqlParameterSource("startedBefore", ts(startedBefore))
                .addValue("now", ts(now))));
    }

    /** Boards actually fetched (not skipped) since {@code since}, by every request. */
    public int boardsFetchedSince(Instant since) {
        Integer count = read(() -> jdbc.queryForObject(FETCHED_SINCE, new MapSqlParameterSource("since", ts(since)),
                Integer.class));
        return count == null ? 0 : count;
    }

    private static Timestamp ts(Instant at) {
        return Timestamp.from(at);
    }

    private static <T> T read(java.util.function.Supplier<T> query) {
        try {
            return query.get();
        } catch (DataAccessException e) {
            throw new JobPersistenceException("crawl request store failed");
        }
    }
}
