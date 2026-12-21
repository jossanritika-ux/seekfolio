package design.seekfolio.accounts;

import design.seekfolio.shared.HttpsOrigin;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * In the {@code prod} profile the account settings must be safe: an https public base URL (the placeholder
 * in application-prod.yml stays unresolved when {@code SEEKFOLIO_PUBLIC_BASE_URL} is unset, which fails
 * the same check), a {@code Secure} session cookie, no developer sign-in, and a signing key of at least 32
 * characters for the unsubscribe link in alert emails (without one, anyone could forge a link that switches
 * another user's alerts off). Anything else stops the start-up, naming the setting and never its value.
 */
@Component
@Profile("prod")
class ProdAccountsGuard {

    ProdAccountsGuard(AccountsProperties properties) {
        if (!HttpsOrigin.isValid(properties.publicBaseUrl())) {
            throw new IllegalStateException("SEEKFOLIO_PUBLIC_BASE_URL must be set to the site's https address "
                    + "(for example https://seekfolio.org) when the prod profile is active");
        }
        if (!properties.session().secureCookie()) {
            throw new IllegalStateException("seekfolio.accounts.session.secure-cookie must be true "
                    + "when the prod profile is active");
        }
        if (properties.devSignInEnabled()) {
            throw new IllegalStateException("seekfolio.accounts.dev-sign-in-enabled must be false "
                    + "when the prod profile is active");
        }
        if (properties.alerts().unsubscribeSecret().length() < AccountsProperties.Alerts.MIN_SECRET_LENGTH) {
            throw new IllegalStateException("SEEKFOLIO_UNSUBSCRIBE_SECRET must be set to at least "
                    + AccountsProperties.Alerts.MIN_SECRET_LENGTH + " random characters when the prod profile is active");
        }
    }
}
