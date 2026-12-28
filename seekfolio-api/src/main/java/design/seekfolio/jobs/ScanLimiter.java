package design.seekfolio.jobs;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

/**
 * The ceiling on the two reads that walk every open posting: the keyword document-frequency scan
 * ({@link JdbcPostingKeywordStore#documentFrequencies}) and the per-skill {@code ILIKE}-plus-regex read
 * ({@link JdbcCustomSkillIndex#idsMentioning}). Both are reachable by any signed-in user with input
 * nothing has cached yet, so without a ceiling a handful of people typing new skills can use up Neon's
 * free compute and every connection in the pool, and the rest of the API stops answering.
 *
 * <p>Two limits, both from {@link ScanProperties}:
 *
 * <ul>
 *   <li><strong>Concurrency.</strong> {@code permits} scans run at once across <em>both</em> lookups
 *       (default 2). A caller that finds none free waits {@code max-wait} (default 3 s) and then gives up with
 *       {@link ScanUnavailableException} rather than queueing behind an unbounded line. The semaphore is
 *       fair, so the waiter that has been there longest goes first.</li>
 *   <li><strong>Per statement.</strong> {@code statement_timeout} is set on the connection for the
 *       duration of the scan and reset after it (default 5 s), so one pathological pattern is cancelled by
 *       PostgreSQL itself instead of holding a permit and a connection for minutes. It is set here, for
 *       these two statements only, and never globally: every other statement in the application keeps
 *       whatever the role's default is. {@code Statement.setQueryTimeout} is set to match, as a second
 *       line of defence from the client side if the server somehow does not honour the first.</li>
 * </ul>
 *
 * <p>A rejection and a cancellation are both {@link ScanUnavailableException}, and every caller answers
 * with a degraded result: a degraded answer is correct here, a 500 is not. Only counts and class names are
 * logged, never a term, a skill or any posting text.
 *
 * <p>A cached answer never reaches this class: both callers look in their own cache before they call,
 * so a repeat costs no permit at all.
 */
@Component
public class ScanLimiter {

    /** The labels that name a scan in the log. Fixed strings: nothing a user typed is ever logged. */
    public static final String KEYWORDS = "keyword-frequencies";
    public static final String CUSTOM_SKILLS = "custom-skill";

    private static final Logger LOG = LoggerFactory.getLogger(ScanLimiter.class);

    /**
     * {@code set_config} rather than {@code SET}, because {@code SET} takes no bound parameter and the
     * milliseconds are configuration, not a literal. {@code false}: the setting is for the session, not a
     * transaction, because these scans run with autocommit on and so are in no transaction to be local to.
     */
    private static final String SET_TIMEOUT = "SELECT set_config('statement_timeout', ?, false)";
    /** Puts the connection back as the pool handed it over: whatever default the role or database sets. */
    private static final String RESET_TIMEOUT = "RESET statement_timeout";

    /** PostgreSQL's {@code query_canceled}: what a statement cancelled by {@code statement_timeout} raises. */
    private static final String QUERY_CANCELED = "57014";

    private final NamedParameterJdbcTemplate jdbc;
    private final ScanProperties properties;
    private final Semaphore permits;
    private final AtomicLong rejected = new AtomicLong();
    private final AtomicLong cancelled = new AtomicLong();

    public ScanLimiter(NamedParameterJdbcTemplate jdbc, ScanProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.permits = new Semaphore(properties.permits(), true);
    }

    /**
     * Runs one scan under both limits and answers with its result.
     *
     * @param what the scan's fixed label, for the log ({@link #KEYWORDS}, {@link #CUSTOM_SKILLS})
     * @param work the statements, against a template bound to the one connection the timeout is set on
     * @throws ScanUnavailableException when no permit came free in time, or PostgreSQL cancelled the
     *                                 statement for running too long
     */
    public <R> R scan(String what, Function<NamedParameterJdbcTemplate, R> work) {
        boolean taken;
        try {
            taken = permits.tryAcquire(properties.maxWait().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ScanUnavailableException("scan interrupted while waiting: what=" + what);
        }
        if (!taken) {
            long count = rejected.incrementAndGet();
            LOG.warn("scan rejected: what={} permits={} waitedMs={} rejectedSoFar={}", what, properties.permits(),
                    properties.maxWait().toMillis(), count);
            throw new ScanUnavailableException("scan rejected: what=" + what + " rejectedSoFar=" + count);
        }
        try {
            return bounded(work);
        } catch (DataAccessException e) {
            if (!wasCancelled(e)) {
                throw e;
            }
            long count = cancelled.incrementAndGet();
            LOG.warn("scan cancelled by statement timeout: what={} timeoutMs={} exception={} cancelledSoFar={}", what,
                    properties.statementTimeout().toMillis(), e.getClass().getSimpleName(), count);
            throw new ScanUnavailableException("scan cancelled: what=" + what + " cancelledSoFar=" + count);
        } finally {
            permits.release();
        }
    }

    /** Scans turned away for want of a permit, and scans PostgreSQL cancelled, since start-up. */
    long rejectedCount() {
        return rejected.get();
    }

    long cancelledCount() {
        return cancelled.get();
    }

    /**
     * The work, on one connection with {@code statement_timeout} set for its duration. The reset in the
     * {@code finally} is what keeps the setting off every other statement, since the pool hands this same
     * connection on afterwards; a connection too broken to be reset is discarded by the pool anyway.
     */
    private <R> R bounded(Function<NamedParameterJdbcTemplate, R> work) {
        return jdbc.getJdbcTemplate().execute((ConnectionCallback<R>) connection -> {
            setTimeout(connection);
            try {
                JdbcTemplate template = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                template.setQueryTimeout((int) Math.max(1, properties.statementTimeout().toSeconds()));
                return work.apply(new NamedParameterJdbcTemplate(template));
            } finally {
                resetTimeout(connection);
            }
        });
    }

    private void setTimeout(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SET_TIMEOUT)) {
            statement.setString(1, Long.toString(properties.statementTimeout().toMillis()));
            statement.execute();
        }
    }

    private static void resetTimeout(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(RESET_TIMEOUT);
        }
    }

    /** Whether PostgreSQL cancelled the statement rather than refusing it for some other reason. */
    private static boolean wasCancelled(DataAccessException e) {
        if (e instanceof QueryTimeoutException) {
            return true;
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && QUERY_CANCELED.equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }
}
