package design.seekfolio.accounts;

import java.util.Locale;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;

/**
 * Whether a request was started by a page on this site. The confirm page of the emailed sign-in link
 * posts a plain {@code <form>} and therefore cannot send {@link CsrfHeaderFilter}'s custom header — a
 * header needs script, and the page deliberately has none so that it works with JavaScript off. The
 * guard here is what replaces it: a browser attaches {@code Origin} to every {@code POST} and
 * {@code Sec-Fetch-Site} to every navigation, and neither can be set by the page making the request, so
 * an auto-submitting form on an attacker's site is refused even though it reaches the endpoint.
 *
 * <p>The rule is "nothing contradicts this origin", not "something proves it":
 *
 * <ul>
 *   <li>{@code Sec-Fetch-Site} present: only {@code same-origin} and {@code none} (the person typed the
 *       address or used a bookmark) pass. {@code same-site} is refused too — a sibling host is not us.</li>
 *   <li>{@code Origin} present: it must be this site's own origin, from
 *       {@code seekfolio.accounts.public-base-url}.</li>
 *   <li>Neither present: allowed. Every browser sends {@code Origin} on a cross-site {@code POST}, so a
 *       request with no {@code Origin} at all is not a browser riding on somebody's cookie; it is curl, a
 *       test, or a very old client, and the single-use 15-minute token is still the credential it has to
 *       produce.</li>
 * </ul>
 */
final class SameOrigin {

    private SameOrigin() {
    }

    /** Whether {@code request} may be treated as started by a page on {@code publicBaseUrl}'s origin. */
    static boolean started(HttpServletRequest request, String publicBaseUrl) {
        String site = request.getHeader("Sec-Fetch-Site");
        if (site != null && !"same-origin".equals(site) && !"none".equals(site)) {
            return false;
        }
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        return origin == null || originOf(publicBaseUrl).equals(origin.toLowerCase(Locale.ROOT));
    }

    /**
     * The {@code scheme://host[:port]} of a configured base URL, lower-cased and without a trailing
     * slash or path — the exact shape a browser puts in {@code Origin}.
     */
    private static String originOf(String publicBaseUrl) {
        String url = publicBaseUrl.strip().toLowerCase(Locale.ROOT);
        int scheme = url.indexOf("//");
        int path = url.indexOf('/', scheme < 0 ? 0 : scheme + 2);
        return path < 0 ? url : url.substring(0, path);
    }
}
