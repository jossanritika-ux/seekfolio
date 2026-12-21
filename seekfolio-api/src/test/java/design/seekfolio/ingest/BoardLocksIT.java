package design.seekfolio.ingest;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Optional;
import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link JdbcBoardLocks} against a real PostgreSQL. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class BoardLocksIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private BoardLocks locks;

    @Autowired
    private DataSource dataSource;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        RegistryTestDatabase.await(POSTGRES);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void aHeldLockCannotBeTakenAgainAndIsFreeAfterClose() {
        Optional<BoardLocks.Held> first = locks.tryLock("greenhouse:alpha");
        assertThat(first).isPresent();

        assertThat(locks.tryLock("greenhouse:alpha")).isEmpty();
        assertThat(locks.tryLock("greenhouse:bravo")).hasValueSatisfying(BoardLocks.Held::close);

        first.get().close();
        first.get().close();

        Optional<BoardLocks.Held> again = locks.tryLock("greenhouse:alpha");
        assertThat(again).isPresent();
        again.get().close();
    }

    @Test
    void theLockLivesOnItsOwnConnectionNotOnAPooledOneThatIsReturned() throws Exception {
        try (BoardLocks.Held held = locks.tryLock("lever:long").orElseThrow()) {
            // Churn the rest of the pool: the lock must survive other connections coming and going.
            for (int i = 0; i < 20; i++) {
                try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
                    s.execute("SELECT 1");
                }
            }
            assertThat(locks.tryLock("lever:long")).isEmpty();
        }
        assertThat(locks.tryLock("lever:long")).hasValueSatisfying(BoardLocks.Held::close);
    }

    @Test
    void aLockIsReleasedWhenTheCrawlOfItsBoardThrows() {
        try {
            try (BoardLocks.Held held = locks.tryLock("ashby:fails").orElseThrow()) {
                throw new IllegalStateException("crawl failed");
            }
        } catch (IllegalStateException expected) {
            // the failure path under test
        }
        assertThat(locks.tryLock("ashby:fails")).hasValueSatisfying(BoardLocks.Held::close);
    }

    @Test
    void closingReleasesEvenWhenTheSessionWasKilledUnderneath() throws Exception {
        BoardLocks.Held held = locks.tryLock("ashby:killed").orElseThrow();
        try (Connection admin = dataSource.getConnection(); Statement s = admin.createStatement()) {
            s.execute("SELECT pg_terminate_backend(pid) FROM pg_locks WHERE locktype = 'advisory' AND granted");
        }

        held.close();

        assertThat(locks.tryLock("ashby:killed")).hasValueSatisfying(BoardLocks.Held::close);
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement();
                ResultSet r = s.executeQuery("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory'")) {
            r.next();
            assertThat(r.getInt(1)).isZero();
        }
    }
}
