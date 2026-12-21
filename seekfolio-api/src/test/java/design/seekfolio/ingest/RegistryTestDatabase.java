package design.seekfolio.ingest;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.TimeUnit;

import org.testcontainers.containers.PostgreSQLContainer;

/** Some container runtimes publish the mapped port a moment after the container reports ready. */
final class RegistryTestDatabase {

    private RegistryTestDatabase() {
    }

    static void await(PostgreSQLContainer<?> postgres) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (true) {
            try (var ignored = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword())) {
                return;
            } catch (SQLException e) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("postgres never became connectable", e);
                }
                try {
                    Thread.sleep(250);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ie);
                }
            }
        }
    }
}
