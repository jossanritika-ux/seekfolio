package design.seekfolio.shared;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The address a request is attributed to, for rate limits and abuse counters. It is the connection's
 * address; a header is believed only when the deployment says a proxy sets it, because otherwise a client
 * could pick its own address — and so its own rate-limit budget.
 *
 * <p>Two shapes of deployment are covered, in this order of preference:
 * <ol>
 *   <li>A proxy chain that is told a shared secret: it sends the real client address in a configured header
 *       and the secret in {@link #PROXY_SECRET_HEADER}. Only that pair is believed, so an address header
 *       arriving from anywhere else is ignored. This is the shape to use when more than one proxy is in
 *       front of the app, because then the last {@code X-Forwarded-For} hop is the previous proxy, not the
 *       client.</li>
 *   <li>Exactly one trusted proxy that appends the client address to {@code X-Forwarded-For}: its last hop,
 *       the one our own proxy added, is used when {@code trustForwarded} is set.</li>
 * </ol>
 * With neither configured the connection's address is used.
 */
public final class ClientAddress {

    private static final String FORWARDED_FOR = "X-Forwarded-For";
    /** Where the proxy puts the shared secret; the header carrying the address itself is configured. */
    public static final String PROXY_SECRET_HEADER = "X-Seekfolio-Proxy-Secret";
    /** The longest textual IP address (an IPv6 with an embedded IPv4 and a scope id stays below this). */
    private static final int MAX_LENGTH = 64;

    private ClientAddress() {
    }

    /** The address with no secret-guarded header configured: {@code X-Forwarded-For} or the connection. */
    public static String of(HttpServletRequest request, boolean trustForwarded) {
        return of(request, trustForwarded, null, null);
    }

    /**
     * @param addressHeader the header a trusted proxy puts the real client address in; blank switches the
     *                      secret-guarded header off entirely
     * @param secret        the secret that same proxy must send in {@link #PROXY_SECRET_HEADER}; blank
     *                      switches the secret-guarded header off entirely
     */
    public static String of(HttpServletRequest request, boolean trustForwarded, String addressHeader,
            String secret) {
        String declared = fromGuardedHeader(request, addressHeader, secret);
        if (declared != null) {
            return declared;
        }
        if (trustForwarded) {
            String forwarded = request.getHeader(FORWARDED_FOR);
            if (forwarded != null && !forwarded.isBlank()) {
                String[] hops = forwarded.split(",");
                String last = hops[hops.length - 1].strip();
                if (looksLikeAddress(last)) {
                    return last;
                }
            }
        }
        return request.getRemoteAddr();
    }

    /** The configured header's value when the request carries the configured secret, else {@code null}. */
    private static String fromGuardedHeader(HttpServletRequest request, String addressHeader, String secret) {
        if (addressHeader == null || addressHeader.isBlank() || secret == null || secret.isBlank()) {
            return null;
        }
        if (!secretMatches(request.getHeader(PROXY_SECRET_HEADER), secret)) {
            return null;
        }
        String declared = request.getHeader(addressHeader.strip());
        if (declared == null) {
            return null;
        }
        String address = declared.strip();
        return looksLikeAddress(address) ? address : null;
    }

    /**
     * Constant-time comparison: a comparison that stops at the first differing character would let a caller
     * learn the secret one character at a time from the response timing. Neither value is ever logged.
     */
    private static boolean secretMatches(String presented, String expected) {
        return presented != null && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8));
    }

    /** Only what an IPv4 or IPv6 literal can contain: a hop that is not one is not a usable rate-limit key. */
    private static boolean looksLikeAddress(String hop) {
        if (hop.isEmpty() || hop.length() > MAX_LENGTH) {
            return false;
        }
        for (int i = 0; i < hop.length(); i++) {
            char c = hop.charAt(i);
            boolean ok = c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F' || c == '.' || c == ':';
            if (!ok) {
                return false;
            }
        }
        return true;
    }
}
