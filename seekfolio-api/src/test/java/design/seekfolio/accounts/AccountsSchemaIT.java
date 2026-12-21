package design.seekfolio.accounts;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** V6 against a real PostgreSQL, migrated by the real Flyway scripts: the constraints hold. */
@Testcontainers
class AccountsSchemaIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Timestamp LATER = Timestamp.from(Instant.parse("2027-01-19T10:00:00Z"));

    private static HikariDataSource pool;

    @BeforeAll
    static void migrate() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(POSTGRES.getJdbcUrl());
        config.setUsername(POSTGRES.getUsername());
        config.setPassword(POSTGRES.getPassword());
        config.setMaximumPoolSize(2);
        pool = new HikariDataSource(config);
        Flyway.configure().dataSource(pool).locations("classpath:db/migration").load().migrate();
    }

    @AfterAll
    static void close() {
        pool.close();
    }

    @BeforeEach
    void empty() throws SQLException {
        execute("DELETE FROM users");
        execute("DELETE FROM login_tokens");
    }

    private static void execute(String sql, Object... args) throws SQLException {
        try (Connection connection = pool.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            statement.execute();
        }
    }

    private static long count(String sql) throws SQLException {
        try (Connection connection = pool.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql);
                ResultSet rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static UUID user(String email) throws SQLException {
        UUID id = UUID.randomUUID();
        execute("INSERT INTO users (id, email) VALUES (?, ?)", id, email);
        return id;
    }

    private static byte[] hash(int seed) {
        byte[] bytes = new byte[32];
        bytes[0] = (byte) seed;
        return bytes;
    }

    @Test
    void aNewUserGetsTheDailyFrequencyAndNoVerification() throws SQLException {
        UUID id = user("a@example.com");
        try (Connection connection = pool.getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT alert_frequency, email_verified_at, deleted_at, created_at FROM users WHERE id = ?")) {
            statement.setObject(1, id);
            try (ResultSet rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("DAILY");
                assertThat(rows.getTimestamp(2)).isNull();
                assertThat(rows.getTimestamp(3)).isNull();
                assertThat(rows.getTimestamp(4)).isNotNull();
            }
        }
    }

    @Test
    void aDuplicateEmailIsRejected() throws SQLException {
        user("a@example.com");
        assertThatThrownBy(() -> user("a@example.com")).isInstanceOf(SQLException.class);
    }

    @Test
    void anEmailIsStoredLowerCaseOrNotAtAll() {
        assertThatThrownBy(() -> user("Alice@Example.com")).isInstanceOf(SQLException.class);
    }

    @Test
    void anInvalidAlertFrequencyIsRejected() throws SQLException {
        UUID id = user("a@example.com");
        for (String good : new String[] {"AFTER_CRAWL", "DAILY", "WEEKLY", "OFF"}) {
            execute("UPDATE users SET alert_frequency = ? WHERE id = ?", good, id);
        }
        assertThatThrownBy(() -> execute("UPDATE users SET alert_frequency = ? WHERE id = ?", "HOURLY", id))
                .isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> execute("UPDATE users SET alert_frequency = NULL WHERE id = ?", id))
                .isInstanceOf(SQLException.class);
    }

    @Test
    void aProviderSubjectBelongsToOneUserOnly() throws SQLException {
        UUID first = user("a@example.com");
        UUID second = user("b@example.com");
        String insert = "INSERT INTO user_identities (user_id, provider, provider_subject) VALUES (?, ?, ?)";
        execute(insert, first, "google", "sub-1");
        assertThatThrownBy(() -> execute(insert, second, "google", "sub-1")).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> execute(insert, second, "other-provider", "x")).isInstanceOf(SQLException.class);
    }

    @Test
    void aLoginTokenHashIsUniqueAndExactlyAShaDigest() throws SQLException {
        String insert = "INSERT INTO login_tokens (id, email, token_hash, expires_at, requested_from) "
                + "VALUES (?, 'a@example.com', ?, ?, '203.0.113.9')";
        execute(insert, UUID.randomUUID(), hash(1), LATER);
        assertThatThrownBy(() -> execute(insert, UUID.randomUUID(), hash(1), LATER)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> execute(insert, UUID.randomUUID(), new byte[8], LATER)).isInstanceOf(SQLException.class);
    }

    @Test
    void aSessionNeedsARealUserAndAnExactDigest() throws SQLException {
        String insert = "INSERT INTO sessions (id_hash, user_id, expires_at) VALUES (?, ?, ?)";
        assertThatThrownBy(() -> execute(insert, hash(1), UUID.randomUUID(), LATER)).isInstanceOf(SQLException.class);
        UUID id = user("a@example.com");
        execute(insert, hash(1), id, LATER);
        assertThatThrownBy(() -> execute(insert, hash(1), id, LATER)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> execute(insert, new byte[31], id, LATER)).isInstanceOf(SQLException.class);
    }

    @Test
    void deletingAUserDeletesTheirIdentitiesAndSessionsOnly() throws SQLException {
        UUID gone = user("a@example.com");
        UUID kept = user("b@example.com");
        int seed = 1;
        for (UUID id : new UUID[] {gone, kept}) {
            execute("INSERT INTO user_identities (user_id, provider, provider_subject) VALUES (?, 'email', ?)",
                    id, id.toString());
            execute("INSERT INTO sessions (id_hash, user_id, expires_at) VALUES (?, ?, ?)", hash(seed++), id, LATER);
        }

        execute("DELETE FROM users WHERE id = ?", gone);

        assertThat(count("SELECT count(*) FROM users")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM user_identities")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM sessions")).isEqualTo(1);
    }
}
