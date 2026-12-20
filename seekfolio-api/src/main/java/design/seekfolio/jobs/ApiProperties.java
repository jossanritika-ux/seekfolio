package design.seekfolio.jobs;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seekfolio.api.*} in application.yml: how the read API is exposed.
 *
 * @param corsOrigin     the one browser origin allowed to read {@code /api/jobs} cross-origin (the
 *                       controller's {@code @CrossOrigin} reads the same property)
 * @param trustForwarded read the client address from {@code X-Forwarded-For} instead of the
 *                       connection; only safe behind a proxy that sets it, so off unless asked
 * @param cacheMaxAge    longest a built response is reused when the crawl status has not changed
 * @param rateLimit      the per-address request budget
 */
@ConfigurationProperties("seekfolio.api")
public record ApiProperties(String corsOrigin, boolean trustForwarded, Duration cacheMaxAge, RateLimit rateLimit) {

    public ApiProperties {
        corsOrigin = corsOrigin == null || corsOrigin.isBlank() ? "http://localhost:8080" : corsOrigin.strip();
        cacheMaxAge = cacheMaxAge == null ? Duration.ofMinutes(1) : cacheMaxAge;
        rateLimit = rateLimit == null ? new RateLimit(0, 0) : rateLimit;
    }

    /**
     * A token bucket per address.
     *
     * @param burst             requests allowed back to back (the bucket size)
     * @param requestsPerMinute the sustained rate the bucket refills at
     */
    public record RateLimit(int burst, int requestsPerMinute) {

        public RateLimit {
            burst = burst > 0 ? burst : 30;
            requestsPerMinute = requestsPerMinute > 0 ? requestsPerMinute : 60;
        }
    }
}
