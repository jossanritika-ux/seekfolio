package design.seekfolio.accounts;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/** Helpers for tests of the alert run over the real database: users with searches, and jobs the crawl "found". */
abstract class AlertIntegrationTest extends AccountsIntegrationTest {

    /** The moment the test clock starts at, and the crawl is taken to have ended. */
    static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    @Autowired
    protected JobRepository jobs;

    @Autowired
    protected AlertService alerts;

    @BeforeEach
    void emptyJobsAndSetTheClock() {
        jdbc.getJdbcTemplate().update("DELETE FROM job");
        clock.advance(java.time.Duration.between(clock.instant(), NOW));
    }

    /** A user with alerts on at {@code frequency}, last alerted at {@code lastAlertAt} (may be null). */
    protected UserId user(String email, String frequency, Instant lastAlertAt) {
        return user(email, frequency, lastAlertAt, NOW.minusSeconds(86_400L * 30));
    }

    /** As above, with the moment the user opted in ({@code null}: they never did). */
    protected UserId user(String email, String frequency, Instant lastAlertAt, Instant consentAt) {
        UUID id = UUID.randomUUID();
        jdbc.getJdbcTemplate().update("""
                INSERT INTO users (id, email, email_verified_at, created_at, alert_frequency, last_alert_at, alert_consent_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)""", id, email, Timestamp.from(NOW), Timestamp.from(NOW.minusSeconds(86_400L * 30)),
                frequency, lastAlertAt == null ? null : Timestamp.from(lastAlertAt),
                consentAt == null ? null : Timestamp.from(consentAt));
        return new UserId(id);
    }

    protected void search(UserId user, String name, String filtersJson) {
        jdbc.getJdbcTemplate().update("""
                INSERT INTO saved_searches (id, user_id, name, filters, created_at)
                VALUES (?, ?, ?, CAST(? AS jsonb), ?)""", UUID.randomUUID(), user.value(), name, filtersJson, Timestamp.from(NOW));
    }

    protected void store(Job... found) {
        jobs.upsertAll(List.of(found));
    }

    protected Instant lastAlertOf(UserId user) {
        Timestamp stamp = jdbc.getJdbcTemplate().queryForObject("SELECT last_alert_at FROM users WHERE id = ?",
                Timestamp.class, user.value());
        return stamp == null ? null : stamp.toInstant();
    }

    protected List<String> loggedJobsOf(UserId user) {
        return jdbc.getJdbcTemplate().queryForList("SELECT job_id FROM alert_log WHERE user_id = ? ORDER BY job_id",
                String.class, user.value());
    }

    protected String frequencyOf(UserId user) {
        return jdbc.getJdbcTemplate().queryForObject("SELECT alert_frequency FROM users WHERE id = ?", String.class,
                user.value());
    }
}
