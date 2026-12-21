package design.seekfolio.accounts;

import java.io.IOException;
import java.util.List;

import design.seekfolio.shared.SignedInUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Signs a request in from its session cookie ({@link SessionCookies}). A cookie that does not resolve (forged,
 * expired, revoked, a deleted account) is simply not a sign-in: the request goes on anonymous, and the
 * rules in {@link SecurityConfiguration} answer 401 where a session is required.
 *
 * <p>Not a bean: Boot would register a filter bean with the servlet container as well, and it would
 * run twice. {@link SecurityConfiguration} creates it inside the security chain.
 */
final class SessionAuthenticationFilter extends OncePerRequestFilter {

    /** Request attribute holding the CSRF value of the session that signed this request in. */
    static final String CSRF_ATTRIBUTE = SessionAuthenticationFilter.class.getName() + ".csrf";

    private static final List<SimpleGrantedAuthority> ROLE_USER = List.of(new SimpleGrantedAuthority("ROLE_USER"));

    private final SessionService sessions;
    private final boolean secureCookie;

    SessionAuthenticationFilter(SessionService sessions, boolean secureCookie) {
        this.sessions = sessions;
        this.secureCookie = secureCookie;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String cookie = SessionCookies.valueOf(request, secureCookie);
        if (cookie != null) {
            sessions.resolve(cookie).ifPresent(user -> {
                SecurityContextHolder.getContext().setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(user, null, ROLE_USER));
                request.setAttribute(CSRF_ATTRIBUTE, SessionService.csrfToken(cookie));
                request.setAttribute(SignedInUser.ID_ATTRIBUTE, user.id().toString());
            });
        }
        chain.doFilter(request, response);
    }
}
