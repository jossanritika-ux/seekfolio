package design.seekfolio.jobs;

import java.time.Duration;

import design.seekfolio.shared.ClientAddress;
import design.seekfolio.shared.RateLimit;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seekfolio.api.*} in application.yml: how the read API is exposed.
 *
 * @param corsOrigin           the one browser origin allowed to read {@code /api/jobs} cross-origin (the
 *                             controller's {@code @CrossOrigin} reads the same property)
 * @param trustForwarded       read the client address from {@code X-Forwarded-For} instead of the
 *                             connection; only safe behind exactly one proxy that sets it, so off unless
 *                             asked
 * @param clientAddressHeader  the header a trusted proxy puts the real client address in, believed only
 *                             when the request also carries {@code clientAddressSecret} in
 *                             {@link ClientAddress#PROXY_SECRET_HEADER}. Empty (the default) switches the
 *                             whole mechanism off. Needed when more than one proxy is in front of the app,
 *                             where the last {@code X-Forwarded-For} hop is the previous proxy, not the
 *                             client
 * @param clientAddressSecret  the secret that proxy must send; empty (the default) switches the mechanism
 *                             off. Never logged and never returned in a response
 * @param cacheMaxAge          longest a built response is reused when the crawl status has not changed
 * @param rateLimit            the per-address request budget
 */
@ConfigurationProperties("seekfolio.api")
public record ApiProperties(String corsOrigin, boolean trustForwarded, String clientAddressHeader,
        String clientAddressSecret, Duration cacheMaxAge, RateLimit rateLimit) {

    public ApiProperties {
        corsOrigin = corsOrigin == null || corsOrigin.isBlank() ? "http://localhost:8080" : corsOrigin.strip();
        clientAddressHeader = clientAddressHeader == null ? "" : clientAddressHeader.strip();
        clientAddressSecret = clientAddressSecret == null ? "" : clientAddressSecret.strip();
        cacheMaxAge = cacheMaxAge == null ? Duration.ofMinutes(1) : cacheMaxAge;
        rateLimit = rateLimit == null ? new RateLimit(0, 0) : rateLimit;
    }
}
