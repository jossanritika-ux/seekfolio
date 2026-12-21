package design.seekfolio.shared;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The address a request is attributed to, for rate limits and abuse counters. It is the connection's
 * address; {@code X-Forwarded-For} (its last hop, the one our own proxy appended) is used only when the
 * deployment says a proxy sets it, because otherwise a client could pick its own address.
 */
public final class ClientAddress {

    private static final String FORWARDED_FOR = "X-Forwarded-For";
    /** The longest textual IP address (an IPv6 with an embedded IPv4 and a scope id stays below this). */
    private static final int MAX_LENGTH = 64;

    private ClientAddress() {
    }

    public static String of(HttpServletRequest request, boolean trustForwarded) {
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
