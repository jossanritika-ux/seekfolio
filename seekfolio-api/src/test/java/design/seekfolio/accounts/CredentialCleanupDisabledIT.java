package design.seekfolio.accounts;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.UUID;

import design.seekfolio.shared.CrawlCompleted;
import design.seekfolio.shared.CrawlEvents;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code seekfolio.accounts.cleanup.enabled=false} switches off the daily run and the run after a crawl. */
@TestPropertySource(properties = "seekfolio.accounts.cleanup.enabled=false")
class CredentialCleanupDisabledIT extends AccountsIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private CrawlEvents events;

    @Test
    void neitherTheTimerNorTheCrawlListenerExistsAndNothingIsDeleted() {
        UUID ann = UUID.randomUUID();
        jdbc.getJdbcTemplate().update("INSERT INTO users (id, email) VALUES (?, 'ann@example.com')", ann);
        jdbc.getJdbcTemplate().update("INSERT INTO sessions (id_hash, user_id, expires_at) VALUES (?, ?, ?)",
                new byte[32], ann, Timestamp.from(clock.instant().minus(Duration.ofDays(3))));

        events.publish(new CrawlCompleted(clock.instant(), true));

        assertThat(context.getBeansOfType(CredentialCleanupScheduler.class)).isEmpty();
        assertThat(context.getBeansOfType(CredentialCleanupListener.class)).isEmpty();
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM sessions", Integer.class)).isEqualTo(1);
    }
}
