package design.seekfolio.accounts;

import java.time.Duration;
import java.time.Instant;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;

/**
 * The session cookie: {@code HttpOnly}, {@code SameSite=Lax}, path {@code /}, no {@code Domain}. Where it
 * is {@code Secure} (always in {@code prod}) it is named {@code __Host-session}, which a browser pins to
 * this host. Where it is not (plain-http development) it is named {@code seekfolio_session}, because a
 * browser silently drops a {@code __Host-} cookie that lacks {@code Secure}. The name follows the
 * setting, for the writer and the reader alike, so a cookie under the plain name is never taken for a
 * session where the prefixed one is required.
 */
final class SessionCookies {

    static final String HOST_NAME = "__Host-session";
    static final String PLAIN_NAME = "seekfolio_session";

    private SessionCookies() {
    }

    /** The cookie's name for the {@code secure-cookie} setting. */
    static String nameFor(boolean secure) {
        return secure ? HOST_NAME : PLAIN_NAME;
    }

    /** The cookie's value under the name the setting asks for, or {@code null} when the request has none. */
    static String valueOf(HttpServletRequest request, boolean secure) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        String name = nameFor(secure);
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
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
        return ResponseCookie.from(nameFor(secure), value)
                .path("/")
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax");
    }
}
