package design.seekfolio.accounts;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import design.seekfolio.security.LogCapture;
import design.seekfolio.shared.CrawlCompleted;
import design.seekfolio.shared.CrawlEvents;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Expired sessions and spent sign-in tokens are deleted, live ones are not, and the send limits keep
 * working. Real PostgreSQL, a clock the test moves.
 */
class CredentialCleanupIT extends AccountsIntegrationTest {

    private static final Duration GRACE = Duration.ofDays(7);

    @Autowired
    private CredentialCleanupService cleanup;

    @Autowired
    private CrawlEvents events;

    @Autowired(required = false)
    private CredentialCleanupScheduler scheduler;

    private int count(String table) {
        return jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private UUID user(String email) {
        UUID id = UUID.randomUUID();
        jdbc.getJdbcTemplate().update("INSERT INTO users (id, email) VALUES (?, ?)", id, email);
        return id;
    }

    private static byte[] hash(int n) {
        byte[] bytes = new byte[32];
        bytes[0] = (byte) n;
        bytes[1] = (byte) (n >> 8);
        return bytes;
    }

    private void session(UUID user, int n, Instant expiresAt) {
        jdbc.getJdbcTemplate().update("INSERT INTO sessions (id_hash, user_id, expires_at) VALUES (?, ?, ?)",
                hash(n), user, Timestamp.from(expiresAt));
    }

    private void token(int n, String email, String from, Instant expiresAt, Instant usedAt) {
        jdbc.getJdbcTemplate().update("INSERT INTO login_tokens (id, email, token_hash, expires_at, used_at, requested_from) "
                + "VALUES (?, ?, ?, ?, ?, ?)", UUID.randomUUID(), email, hash(n), Timestamp.from(expiresAt),
                usedAt == null ? null : Timestamp.from(usedAt), from);
    }

    @Test
    void expiredSessionsAreDeletedAndLiveOnesAreNot() {
        Instant now = clock.instant();
        UUID ann = user("ann@example.com");
        session(ann, 1, now.minusSeconds(1));
        session(ann, 2, now.minus(Duration.ofDays(90)));
        session(ann, 3, now);
        session(ann, 4, now.plusSeconds(1));
        session(ann, 5, now.plus(Duration.ofDays(30)));

        assertThat(cleanup.purgeExpiredSessions(now)).isEqualTo(2);

        assertThat(count("sessions")).isEqualTo(3);
        assertThat(jdbc.getJdbcTemplate().queryForList("SELECT expires_at FROM sessions", Timestamp.class))
                .allSatisfy(t -> assertThat(t.toInstant()).isAfterOrEqualTo(now));
        assertThat(cleanup.purgeExpiredSessions(now)).as("nothing more to delete").isZero();
        assertThat(count("users")).as("the user stays").isEqualTo(1);
    }

    @Test
    void tokensExpiredOrUsedLongerAgoThanTheGraceAreDeletedAndTheBoundaryHolds() {
        Instant now = clock.instant();
        Instant cutoff = now.minus(GRACE);
        token(1, "a@example.com", "10.9.0.1", cutoff.minusSeconds(1), null);                    // expired past the grace
        token(2, "b@example.com", "10.9.0.2", cutoff, null);                                     // expired exactly at it: kept
        token(3, "c@example.com", "10.9.0.3", cutoff.plusSeconds(1), null);                      // expired inside the grace
        token(4, "d@example.com", "10.9.0.4", now.plus(Duration.ofMinutes(10)), null);          // live, unused
        token(5, "e@example.com", "10.9.0.5", now.minus(Duration.ofDays(30)), now.minus(Duration.ofDays(30)));
        token(6, "f@example.com", "10.9.0.6", now.plus(Duration.ofMinutes(1)), cutoff.minusSeconds(1)); // used past the grace
        token(7, "g@example.com", "10.9.0.7", now.plus(Duration.ofMinutes(10)), now.minus(Duration.ofHours(1))); // used lately

        assertThat(cleanup.purgeSpentTokens(now, GRACE)).isEqualTo(3);

        assertThat(jdbc.getJdbcTemplate().queryForList("SELECT email FROM login_tokens ORDER BY email", String.class))
                .containsExactly("b@example.com", "c@example.com", "d@example.com", "g@example.com");
        assertThat(cleanup.purgeSpentTokens(now, GRACE)).isZero();
        assertThat(cleanup.purgeSpentTokens(now.plusSeconds(1), GRACE)).as("one second on, the boundary row goes").isEqualTo(1);
    }

    @Test
    void aSevenDayGraceDoesNotChangeWhatTheSendLimitsCount() throws Exception {
        for (int i = 0; i < 5; i++) {
            askForLink("ann@example.com");
        }
        askForLink("ann@example.com");
        assertThat(mailer.sent()).as("the sixth request is over the per-address limit").hasSize(5);

        cleanup.run(clock.instant());
        clock.advance(Duration.ofMinutes(30));
        cleanup.run(clock.instant());
        askForLink("ann@example.com");
        assertThat(mailer.sent()).as("cleanup removed nothing the limit still counts").hasSize(5);
        assertThat(count("login_tokens")).isEqualTo(5);

        clock.advance(Duration.ofMinutes(31));
        cleanup.run(clock.instant());
        askForLink("ann@example.com");
        assertThat(mailer.sent()).as("an hour on the window has moved, cleanup or not").hasSize(6);

        clock.advance(Duration.ofDays(8));
        cleanup.run(clock.instant());
        assertThat(count("login_tokens")).as("old tokens are gone after the grace").isZero();
        askForLink("ann@example.com");
        assertThat(mailer.sent()).hasSize(7);
    }

    @Test
    void theLogHoldsTheTwoCountsAndNoValue() {
        Instant now = clock.instant();
        UUID ann = user("canary-clean-5b1e@example.com");
        session(ann, 1, now.minusSeconds(5));
        token(2, "canary-clean-5b1e@example.com", "203.0.113.77", now.minus(Duration.ofDays(9)), null);
        token(3, "canary-clean-5b1e@example.com", "203.0.113.77", now.minus(Duration.ofDays(9)), null);

        try (LogCapture logs = new LogCapture("design.seekfolio", "org.springframework", "org.postgresql", "com.zaxxer.hikari")) {
            cleanup.run(now);

            assertThat(logs.text()).contains("deleted 1 expired sessions and 2 spent sign-in tokens")
                    .doesNotContain("canary-clean-5b1e", "203.0.113.77", "@example.com");
        }
    }

    @Test
    void aCrawlThatEndsRunsTheCleanupAndAFailingOneNeverFailsTheCrawl() {
        Instant now = clock.instant();
        UUID ann = user("ann@example.com");
        session(ann, 1, now.minusSeconds(5));
        token(2, "ann@example.com", "10.9.0.1", now.minus(Duration.ofDays(9)), null);

        events.publish(new CrawlCompleted(now, false));

        assertThat(count("sessions")).isZero();
        assertThat(count("login_tokens")).isZero();
        try (LogCapture logs = new LogCapture("design.seekfolio")) {
            // No finish time: the cleanup throws, the bus contains it, the log names only the class.
            events.publish(new CrawlCompleted(null, true));

            assertThat(logs.text()).contains("credential cleanup failed: NullPointerException");
        }
    }

    @Test
    void theDailyRunIsScheduledInServeMode() throws Exception {
        Instant now = clock.instant();
        session(user("ann@example.com"), 1, now.minusSeconds(5));
        assertThat(scheduler).as("on by default in a web application").isNotNull();

        scheduler.run();

        assertThat(count("sessions")).isZero();
        assertThat(CredentialCleanupScheduler.class.getDeclaredMethod("run").getAnnotation(
                org.springframework.scheduling.annotation.Scheduled.class).fixedDelayString()).contains("P1D");
    }
}
