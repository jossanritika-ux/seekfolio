package design.seekfolio.jobs;

import java.net.URI;
import java.net.URISyntaxException;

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
        if (!isHttpsOrigin(properties.corsOrigin())) {
            throw new IllegalStateException("SEEKFOLIO_API_CORS_ORIGIN must be set to the site's https origin "
                    + "(for example https://seekfolio.org) when the prod profile is active");
        }
    }

    private static boolean isHttpsOrigin(String value) {
        try {
            URI uri = new URI(value);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && (uri.getRawPath() == null || uri.getRawPath().isEmpty())
                    && uri.getRawQuery() == null && uri.getRawFragment() == null;
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
