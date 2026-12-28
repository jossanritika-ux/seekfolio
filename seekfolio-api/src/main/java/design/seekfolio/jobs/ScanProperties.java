package design.seekfolio.jobs;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seekfolio.scans.*} in application.yml: the ceiling on the two full-table reads a signed-in user
 * can set off with new input — the keyword document-frequency scan
 * ({@link JdbcPostingKeywordStore#documentFrequencies}) and the per-skill {@code ILIKE}-plus-regex read
 * ({@link JdbcCustomSkillIndex#idsMentioning}). See {@link ScanLimiter}.
 *
 * @param permits          scans in flight across both lookups together, at most
 * @param maxWait          how long a caller waits for a permit before it gives up and degrades
 * @param statementTimeout how long one of these statements may run before PostgreSQL cancels it
 */
@ConfigurationProperties("seekfolio.scans")
public record ScanProperties(int permits, Duration maxWait, Duration statementTimeout) {

    public ScanProperties {
        permits = permits > 0 ? permits : 2;
        maxWait = positive(maxWait) ? maxWait : Duration.ofSeconds(3);
        statementTimeout = positive(statementTimeout) ? statementTimeout : Duration.ofSeconds(5);
    }

    private static boolean positive(Duration duration) {
        return duration != null && !duration.isNegative() && !duration.isZero();
    }
}
