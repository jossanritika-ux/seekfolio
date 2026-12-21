package design.seekfolio.shared;

import java.net.URI;
import java.net.URISyntaxException;

/** The shape both production guards demand of a configured address: an {@code https} origin. */
public final class HttpsOrigin {

    private HttpsOrigin() {
    }

    /** True for scheme {@code https}, a host and an optional port; no user info, path, query or fragment. */
    public static boolean isValid(String value) {
        if (value == null) {
            return false;
        }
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
