package design.seekfolio.accounts;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code seekfolio.accounts.cleanup.purge-deleted-accounts=false} keeps the daily credential cleanup and
 * leaves the account purge to a crawl, as it was before. The switch is its own: the cleanup still runs.
 */
@TestPropertySource(properties = "seekfolio.accounts.cleanup.purge-deleted-accounts=false")
class AccountPurgeScheduleOffIT extends AccountsIntegrationTest {

    @Autowired
    private CredentialCleanupScheduler scheduler;

    @Test
    void theDailyRunStillCleansCredentialsButErasesNoAccount() {
        UUID ann = UUID.randomUUID();
        jdbc.getJdbcTemplate().update("INSERT INTO users (id, email, deleted_at) VALUES (?, 'ann@example.com', ?)",
                ann, Timestamp.from(clock.instant().minus(Duration.ofDays(30))));
        jdbc.getJdbcTemplate().update("INSERT INTO sessions (id_hash, user_id, expires_at) VALUES (?, ?, ?)",
                new byte[32], ann, Timestamp.from(clock.instant().minus(Duration.ofDays(3))));

        scheduler.run();

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM sessions", Integer.class))
                .as("the credential cleanup is untouched by this switch").isZero();
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM users", Integer.class))
                .as("the account waits for a crawl, as before").isEqualTo(1);
    }
}
