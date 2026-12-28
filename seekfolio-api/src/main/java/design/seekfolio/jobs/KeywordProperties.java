package design.seekfolio.jobs;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seekfolio.keywords.*} in application.yml: the limits of {@code GET /api/jobs/{id}/keywords}.
 *
 * @param maxCandidates   phrases of one posting whose document frequency is looked up, at most
 * @param top             keywords returned
 * @param ttl             how long a document frequency, the open-posting count and a posting's answer are reused
 * @param dfCacheSize     phrases whose document frequency is kept in memory, at most
 * @param resultCacheSize postings whose answer is kept in memory, at most
 */
@ConfigurationProperties("seekfolio.keywords")
public record KeywordProperties(int maxCandidates, int top, Duration ttl, int dfCacheSize, int resultCacheSize) {

    public KeywordProperties {
        maxCandidates = maxCandidates > 0 ? Math.min(maxCandidates, 200) : 60;
        top = top > 0 ? top : 20;
        ttl = ttl == null || ttl.isNegative() || ttl.isZero() ? Duration.ofHours(6) : ttl;
        dfCacheSize = dfCacheSize > 0 ? dfCacheSize : 20_000;
        resultCacheSize = resultCacheSize > 0 ? resultCacheSize : 500;
    }
}
