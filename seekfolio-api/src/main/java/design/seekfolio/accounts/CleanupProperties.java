package design.seekfolio.accounts;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code seekfolio.accounts.cleanup.*} in application.yml.
 *
 * @param enabled    runs the credential cleanup after each crawl and daily in serve mode; off stops both
 * @param tokenGrace how long a sign-in token is kept after it expires or is used, before it is deleted (at
 *                   least one hour, the window of the send limits)
 * @param requestRetention how long a finished emergency crawl request is kept before it is deleted
 * @param purgeDeletedAccounts also erases every account deleted longer ago than
 *                   {@code seekfolio.accounts.purge-after} on the same daily run in serve mode (see
 *                   {@link CredentialCleanupScheduler}); off leaves the purge to a crawl, and a host that
 *                   never crawls then never purges
 */
@ConfigurationProperties("seekfolio.accounts.cleanup")
public record CleanupProperties(@DefaultValue("true") boolean enabled, Duration tokenGrace,
        Duration requestRetention, @DefaultValue("true") boolean purgeDeletedAccounts) {

    /** No request retention setting: the default, 30 days. */
    public CleanupProperties(boolean enabled, Duration tokenGrace) {
        this(enabled, tokenGrace, null);
    }

    /** No account-purge setting: on, as application.yml has it. */
    public CleanupProperties(boolean enabled, Duration tokenGrace, Duration requestRetention) {
        this(enabled, tokenGrace, requestRetention, true);
    }

    @ConstructorBinding
    public CleanupProperties {
        // Never shorter than the window the send limits count over: they count tokens by their expiry.
        tokenGrace = tokenGrace == null || tokenGrace.isNegative() ? Duration.ofDays(7)
                : tokenGrace.compareTo(LoginTokenService.WINDOW) < 0 ? LoginTokenService.WINDOW : tokenGrace;
        requestRetention = requestRetention == null || requestRetention.isNegative() ? Duration.ofDays(30) : requestRetention;
    }
}
