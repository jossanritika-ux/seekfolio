package design.seekfolio.accounts;

import java.time.Duration;
import java.time.Instant;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;

/**
 * The {@code __Host-session} cookie: {@code HttpOnly}, {@code SameSite=Lax}, path {@code /}, no
 * {@code Domain}, and {@code Secure} when configured (a browser accepts a {@code __Host-} cookie only
 * with {@code Secure}; the plain-http development setting is therefore for tools that ignore the rule).
 */
final class SessionCookies {

    static final String NAME = "__Host-session";

    private SessionCookies() {
    }

    /** The cookie's value, or {@code null} when the request has none. */
    static String valueOf(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    /** A {@code Set-Cookie} header value that starts the session. */
    static String set(SessionService.SessionCookie session, Instant now, boolean secure) {
        return base(session.value(), secure)
                .maxAge(Duration.between(now, session.expiresAt()))
                .build().toString();
    }

    /** A {@code Set-Cookie} header value that removes the cookie from the browser. */
    static String clear(boolean secure) {
        return base("", secure).maxAge(Duration.ZERO).build().toString();
    }

    private static ResponseCookie.ResponseCookieBuilder base(String value, boolean secure) {
        return ResponseCookie.from(NAME, value)
                .path("/")
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax");
    }
}
