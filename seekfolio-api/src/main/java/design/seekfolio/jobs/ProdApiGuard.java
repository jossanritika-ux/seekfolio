package design.seekfolio.jobs;

import design.seekfolio.shared.HttpsOrigin;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * In the {@code prod} profile the CORS origin is required (application-prod.yml gives it no default)
 * and must be an {@code https} origin: scheme, host and optional port, no path. Anything else, or an
 * unset {@code SEEKFOLIO_API_CORS_ORIGIN} (the placeholder stays unresolved), stops the start-up.
 */
@Component
@Profile("prod")
class ProdApiGuard {

    ProdApiGuard(ApiProperties properties) {
        if (!HttpsOrigin.isValid(properties.corsOrigin())) {
            throw new IllegalStateException("SEEKFOLIO_API_CORS_ORIGIN must be set to the site's https origin "
                    + "(for example https://seekfolio.org) when the prod profile is active");
        }
    }
}
