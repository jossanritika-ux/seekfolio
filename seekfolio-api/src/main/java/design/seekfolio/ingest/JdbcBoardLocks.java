package design.seekfolio.ingest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * PostgreSQL session-level advisory locks. Each held lock owns a dedicated connection taken from
 * the pool for as long as the lock is held, because the lock belongs to the session: it must be
 * released on the very connection that took it. If the explicit unlock fails the connection is
 * aborted, which ends the session and with it the lock.
 */
@Component
public class JdbcBoardLocks implements BoardLocks {

    private static final Logger LOG = LoggerFactory.getLogger(JdbcBoardLocks.class);

    private static final String TRY_LOCK = "SELECT pg_try_advisory_lock(?)";
    private static final String UNLOCK = "SELECT pg_advisory_unlock(?)";

    private final DataSource dataSource;

    public JdbcBoardLocks(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public Optional<Held> tryLock(String boardId) {
        long key = keyOf(boardId);
        Connection connection = null;
        try {
            connection = dataSource.getConnection();
            if (query(connection, TRY_LOCK, key)) {
                Held held = new Lock(connection, key);
                connection = null;
                return Optional.of(held);
            }
            return Optional.empty();
        } catch (SQLException e) {
            throw new IllegalStateException("board lock unavailable", e);
        } finally {
            if (connection != null) {
                closeQuietly(connection);
            }
        }
    }

    /** The first eight bytes of the id's SHA-256, so unrelated ids practically never share a lock. */
    static long keyOf(String boardId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(boardId.getBytes(StandardCharsets.UTF_8));
            long key = 0;
            for (int i = 0; i < 8; i++) {
                key = (key << 8) | (digest[i] & 0xff);
            }
            return key;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean query(Connection connection, String sql, long key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, key);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() && rows.getBoolean(1);
            }
        }
    }

    private static void closeQuietly(Connection connection) {
        try {
            connection.close();
        } catch (SQLException e) {
            LOG.warn("board lock connection did not close cleanly");
        }
    }

    private static final class Lock implements Held {
        private Connection connection;
        private final long key;

        Lock(Connection connection, long key) {
            this.connection = connection;
            this.key = key;
        }

        @Override
        public synchronized void close() {
            if (connection == null) {
                return;
            }
            Connection held = connection;
            connection = null;
            try {
                if (!query(held, UNLOCK, key)) {
                    LOG.warn("board lock was not held at release");
                }
            } catch (SQLException e) {
                LOG.warn("board lock release failed; ending its session");
                try {
                    held.abort(Runnable::run);
                    return;
                } catch (SQLException ignored) {
                    // fall through to close
                }
            }
            closeQuietly(held);
        }
    }
}
