package design.seekfolio.accounts;

import design.seekfolio.shared.HttpsOrigin;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * In the {@code prod} profile the account settings must be safe: an https public base URL (the placeholder
 * in application-prod.yml stays unresolved when {@code SEEKFOLIO_PUBLIC_BASE_URL} is unset, which fails
 * the same check), a {@code Secure} session cookie, and no developer sign-in. Anything else stops the
 * start-up, naming the setting and never its value.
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
    }
}
