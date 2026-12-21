package design.seekfolio.accounts;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seekfolio.accounts.*} in application.yml.
 *
 * @param publicBaseUrl    the site's own address, the start of every link we email (https in {@code prod})
 * @param session          the browser session
 * @param links            the emailed sign-in link
 * @param devSignInEnabled lets a developer sign in without an email; never true in {@code prod}
 * @param alerts           the alert emails
 * @param purgeAfter       how long a deleted account is kept before the purge removes it for good
 */
@ConfigurationProperties("seekfolio.accounts")
public record AccountsProperties(String publicBaseUrl, Session session, LoginLinks links, boolean devSignInEnabled,
        Alerts alerts, Duration purgeAfter) {

    public AccountsProperties {
        publicBaseUrl = publicBaseUrl == null || publicBaseUrl.isBlank() ? "http://localhost:8080" : publicBaseUrl.strip();
        session = session == null ? new Session(null, false) : session;
        links = links == null ? new LoginLinks(null, 0, 0) : links;
        alerts = alerts == null ? new Alerts(0, null) : alerts;
        purgeAfter = purgeAfter == null || purgeAfter.isNegative() || purgeAfter.isZero() ? Duration.ofDays(7) : purgeAfter;
    }

    /**
     * @param lifetime     how long a session lasts without use (it slides on each use)
     * @param secureCookie sets the cookie's {@code Secure} flag; off only for plain-http development
     */
    public record Session(Duration lifetime, boolean secureCookie) {

        public Session {
            lifetime = lifetime == null || lifetime.isNegative() || lifetime.isZero() ? Duration.ofDays(30) : lifetime;
        }
    }

    /**
     * @param lifetime          how long an emailed link works
     * @param perAddressPerHour links one email address can ask for per hour
     * @param perIpPerHour      links one client address can ask for per hour
     */
    public record LoginLinks(Duration lifetime, int perAddressPerHour, int perIpPerHour) {

        public LoginLinks {
            lifetime = lifetime == null || lifetime.isNegative() || lifetime.isZero() ? Duration.ofMinutes(15) : lifetime;
            perAddressPerHour = perAddressPerHour > 0 ? perAddressPerHour : 5;
            perIpPerHour = perIpPerHour > 0 ? perIpPerHour : 20;
        }
    }

    /**
     * @param maxJobsPerEmail   most jobs one alert email lists
     * @param unsubscribeSecret the key that signs the unsubscribe link in every alert email; at least 32
     *                          characters and required in {@code prod} (see {@link ProdAccountsGuard}); never
     *                          logged and left out of {@link #toString()}. Blank outside {@code prod} means a
     *                          fixed development key, so a developer needs no setting.
     */
    public record Alerts(int maxJobsPerEmail, String unsubscribeSecret) {

        /** The key used when none is set outside {@code prod}. Public in the source, so it protects nothing. */
        static final String DEVELOPMENT_SECRET = "development-only-unsubscribe-key-not-a-secret";
        static final int MIN_SECRET_LENGTH = 32;

        public Alerts {
            maxJobsPerEmail = maxJobsPerEmail > 0 ? maxJobsPerEmail : 25;
            unsubscribeSecret = unsubscribeSecret == null ? "" : unsubscribeSecret.strip();
        }

        /** The key to sign with: the configured one, or the development key when none is configured. */
        String signingKey() {
            return unsubscribeSecret.isEmpty() ? DEVELOPMENT_SECRET : unsubscribeSecret;
        }

        @Override
        public String toString() {
            return "Alerts[maxJobsPerEmail=" + maxJobsPerEmail + "]";
        }
    }
}
