package design.seekfolio.jobs;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.function.Supplier;
import javax.sql.DataSource;

import org.springframework.stereotype.Component;

/**
 * {@link CrawlLock} as a PostgreSQL <em>session</em> advisory lock. A session lock belongs to one
 * connection, so the connection is held for the whole crawl and the lock is released on that same
 * connection. If this process dies the connection dies with it and PostgreSQL drops the lock, so
 * a crashed crawl never leaves a stale one behind.
 *
 * <p>Errors carry no cause for the reason {@link JobPersistenceException} gives.
 */
@Component
public class JdbcCrawlLock implements CrawlLock {

    /** The one lock key every crawl uses ("SEEKCRAW" in ASCII). */
    public static final long KEY = 0x5345454B43524157L;

    private static final String TRY_LOCK = "SELECT pg_try_advisory_lock(?)";
    private static final String UNLOCK = "SELECT pg_advisory_unlock(?)";

    private final DataSource dataSource;

    public JdbcCrawlLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public <T> Optional<T> runExclusively(Supplier<T> work) {
        Connection connection;
        try {
            connection = dataSource.getConnection();
        } catch (SQLException e) {
            throw new JobPersistenceException("crawl lock failed, sqlstate " + e.getSQLState());
        }
        try {
            if (!query(connection, TRY_LOCK)) {
                return Optional.empty();
            }
            try {
                return Optional.ofNullable(work.get());
            } finally {
                release(connection);
            }
        } catch (SQLException e) {
            throw new JobPersistenceException("crawl lock failed, sqlstate " + e.getSQLState());
        } finally {
            close(connection);
        }
    }

    /** Gives the lock back; if that cannot be confirmed the connection is dropped, which frees it too. */
    private static void release(Connection connection) {
        try {
            if (query(connection, UNLOCK)) {
                return;
            }
        } catch (SQLException e) {
            // fall through: drop the connection below
        }
        try {
            connection.abort(Runnable::run);
        } catch (SQLException | RuntimeException e) {
            // nothing more can be done from here
        }
    }

    private static void close(Connection connection) {
        try {
            connection.close();
        } catch (SQLException e) {
            // a pooled connection that will not close is the pool's problem
        }
    }

    private static boolean query(Connection connection, String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, KEY);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }
}
