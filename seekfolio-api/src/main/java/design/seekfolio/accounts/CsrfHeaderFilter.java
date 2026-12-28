package design.seekfolio.accounts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * A signed-in {@code POST}, {@code PUT}, {@code DELETE} or {@code PATCH} must carry the header
 * {@code X-SeekFolio-CSRF} with the value derived from its session ({@code GET /api/me} hands it to
 * the page). A page on another site can make the browser send the cookie but cannot set a custom
 * header without a cross-origin preflight, which this API never grants. A mismatch is a 403 with
 * {@code {"error":"csrf"}}; {@code GET} never changes state, so it is not checked.
 *
 * <p>A request with no session has no cookie for another site to ride on, so it is not checked here:
 * it is answered 401 where a session is required. The two sign-in requests that create a session
 * ({@code /api/auth/email}, {@code /api/auth/dev}) are exempt for the same reason, and so is the
 * emailed link's confirm {@code POST}; see {@link #VERIFY}.
 */
final class CsrfHeaderFilter extends OncePerRequestFilter {

    static final String HEADER = "X-SeekFolio-CSRF";

    private static final Set<String> UNSAFE = Set.of("POST", "PUT", "DELETE", "PATCH");
    private static final Set<String> NO_SESSION_YET = Set.of("/api/auth/email", "/api/auth/dev");
    /** Opened from a mail client, which has no session: the signed token in the link is the credential. */
    private static final String UNSUBSCRIBE = "/api/alerts/unsubscribe";
    /**
     * Posted by the sign-in confirm page's plain {@code <form>}. That page carries no script on purpose,
     * so it cannot set this header at all; it is guarded instead by {@link SameOrigin} in
     * {@link AuthController}, plus the emailed token's own single use and 15-minute life. Exempt for the
     * signed-in case too: signing in again while a session is held is an ordinary thing to do, and that
     * request would otherwise arrive with a session and no header.
     */
    private static final String VERIFY = "/api/auth/email/verify";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !UNSAFE.contains(request.getMethod()) || NO_SESSION_YET.contains(request.getRequestURI())
                || UNSUBSCRIBE.equals(request.getRequestURI()) || VERIFY.equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Object expected = request.getAttribute(SessionAuthenticationFilter.CSRF_ATTRIBUTE);
        if (expected instanceof String token) {
            String given = request.getHeader(HEADER);
            boolean match = given != null && TokenHasher.constantTimeEquals(
                    token.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
            if (!match) {
                SecurityConfiguration.writeError(response, 403, "csrf");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
