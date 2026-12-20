package design.seekfolio.jobs;

import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The crawl lock against a real PostgreSQL: two attempts at once cannot both run, the lock comes back
 * after the work (even a failed one, even on a pooled connection that is never closed for real), and
 * an unreachable database is an error rather than a skip.
 */
@Testcontainers
class JdbcCrawlLockIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    /** One pooled connection: a released lock must really be released, since closing only returns it to the pool. */
    private HikariDataSource pool;
    private JdbcCrawlLock lock;

    @BeforeEach
    void connect() throws Exception {
        awaitConnectable();
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(POSTGRES.getJdbcUrl());
        config.setUsername(POSTGRES.getUsername());
        config.setPassword(POSTGRES.getPassword());
        config.setMaximumPoolSize(1);
        pool = new HikariDataSource(config);
        lock = new JdbcCrawlLock(pool);
    }

    @AfterEach
    void disconnect() {
        pool.close();
    }

    /** Some container runtimes publish the mapped port a moment after the container reports ready. */
    private static void awaitConnectable() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (true) {
            try (Connection ignored = connection()) {
                return;
            } catch (SQLException e) {
                if (System.nanoTime() > deadline) {
                    throw e;
                }
                Thread.sleep(250);
            }
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static int advisoryLocksHeld() throws SQLException {
        try (Connection c = connection();
                ResultSet rs = c.createStatement()
                        .executeQuery("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory'")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @Test
    void runsTheWorkAndHandsBackItsResult() {
        assertThat(lock.runExclusively(() -> "done")).contains("done");
    }

    @Test
    void aSecondAttemptWhileTheFirstIsRunningDoesNotRunAndTheLockIsFreeAfterwards() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        // A second lock object on its own connections: another process, as far as PostgreSQL can tell.
        JdbcCrawlLock other = new JdbcCrawlLock(otherDataSource());

        CompletableFuture<Optional<String>> first = CompletableFuture.supplyAsync(() -> lock.runExclusively(() -> {
            runs.incrementAndGet();
            inside.countDown();
            await(release);
            return "first";
        }));
        assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();

        Optional<String> second = other.runExclusively(() -> {
            runs.incrementAndGet();
            return "second";
        });

        assertThat(second).as("the lock was taken, so the second crawl must not run").isEmpty();
        assertThat(runs).hasValue(1);
        release.countDown();
        assertThat(first.get(10, TimeUnit.SECONDS)).contains("first");
        assertThat(other.runExclusively(() -> "second, later")).contains("second, later");
        assertThat(advisoryLocksHeld()).isZero();
    }

    @Test
    void theLockIsReleasedWhenTheWorkThrows() throws Exception {
        assertThatThrownBy(() -> lock.runExclusively(() -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(advisoryLocksHeld()).as("a failed crawl must not leave the lock held").isZero();
        assertThat(lock.runExclusively(() -> "again")).contains("again");
    }

    @Test
    void anUnreachableDatabaseIsAnErrorWithNoCauseNotASkip() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:postgresql://localhost:" + closedPort + "/seekfolio");
        config.setUsername("u");
        config.setPassword("p");
        config.setInitializationFailTimeout(-1);
        config.setConnectionTimeout(1000);
        try (HikariDataSource dead = new HikariDataSource(config)) {
            assertThatThrownBy(() -> new JdbcCrawlLock(dead).runExclusively(() -> "never"))
                    .isInstanceOf(JobPersistenceException.class)
                    .hasMessageStartingWith("crawl lock failed")
                    .hasNoCause();
        }
    }

    private javax.sql.DataSource otherDataSource() {
        return new org.springframework.jdbc.datasource.DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
