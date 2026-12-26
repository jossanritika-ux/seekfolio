package design.seekfolio.accounts;

import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import design.seekfolio.jobs.ApiProperties;
import design.seekfolio.shared.ClientAddress;
import design.seekfolio.shared.RateLimit;
import design.seekfolio.shared.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Email-link sign-in: {@code POST /api/auth/email} asks for a link, {@code GET /api/auth/email/verify}
 * spends it and starts the session, {@code POST /api/auth/logout} ends it.
 *
 * <p>Asking for a link answers {@code 202 {"status":"sent"}} for every well-formed address, whether or
 * not it has an account and whether or not a mail went out, so the answer reveals nothing. Requests
 * are also rationed per client address in the short term (429 with {@code Retry-After});
 * the hourly limits per address and per client live in {@link LoginTokenService}.
 */
@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/auth")
class AuthController {

    /** Back-to-back requests one client address may make to the sign-in endpoints, and the sustained rate. */
    private static final RateLimit BURST_LIMIT = new RateLimit(20, 30);
    private static final int MAX_EMAIL_LENGTH = 254;
    private static final int MAX_LOCAL_LENGTH = 64;
    private static final Pattern EMAIL = Pattern.compile(
            "[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"
                    + "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+");

    private final LoginTokenService tokens;
    private final SessionService sessions;
    private final AccountsProperties properties;
    private final ApiProperties api;
    private final Clock clock;
    private final RateLimiter limiter;

    AuthController(LoginTokenService tokens, SessionService sessions, AccountsProperties properties,
            ApiProperties api, Clock clock) {
        this.tokens = tokens;
        this.sessions = sessions;
        this.properties = properties;
        this.api = api;
        this.clock = clock;
        this.limiter = new RateLimiter(BURST_LIMIT, clock);
    }

    /** The body of {@code POST /api/auth/email} and {@code POST /api/auth/dev}. */
    record EmailRequest(String email) {
    }

    @PostMapping(path = "/email", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, String>> requestLink(HttpServletRequest request, @RequestBody EmailRequest body) {
        ResponseEntity<Map<String, String>> limited = limited(request);
        if (limited != null) {
            return limited;
        }
        Optional<String> email = normalise(body.email());
        if (email.isEmpty()) {
            return error(HttpStatus.BAD_REQUEST, "bad_email");
        }
        tokens.request(email.get(), clientAddress(request));
        return ResponseEntity.accepted().contentType(MediaType.APPLICATION_JSON).body(Map.of("status", "sent"));
    }

    @GetMapping("/email/verify")
    ResponseEntity<?> verify(HttpServletRequest request, @RequestParam(value = "token", required = false) String token) {
        ResponseEntity<Map<String, String>> limited = limited(request);
        if (limited != null) {
            return limited;
        }
        Optional<UserId> user = tokens.consume(token);
        if (user.isEmpty()) {
            return redirect("/?login=expired").build();
        }
        // Whatever session cookie the browser held before is ended, and the new one has a fresh id:
        // a session id planted before sign-in is worthless after it.
        String old = SessionCookies.valueOf(request, properties.session().secureCookie());
        if (old != null) {
            sessions.revoke(old);
        }
        SessionService.SessionCookie session = sessions.create(user.get(), request.getHeader(HttpHeaders.USER_AGENT));
        return redirect("/")
                .header(HttpHeaders.SET_COOKIE, SessionCookies.set(session, clock.instant(), properties.session().secureCookie()))
                .build();
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(HttpServletRequest request) {
        String cookie = SessionCookies.valueOf(request, properties.session().secureCookie());
        if (cookie != null) {
            sessions.revoke(cookie);
        }
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, SessionCookies.clear(properties.session().secureCookie()))
                .cacheControl(CacheControl.noStore())
                .build();
    }

    /** A redirect that keeps the link's token out of any Referer header and out of caches. */
    private static ResponseEntity.BodyBuilder redirect(String location) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, location)
                .header("Referrer-Policy", "no-referrer")
                .cacheControl(CacheControl.noStore());
    }

    /** 429 with the whole seconds to wait, or {@code null} when the client may go on. */
    private ResponseEntity<Map<String, String>> limited(HttpServletRequest request) {
        long wait = limiter.tryAcquire(clientAddress(request));
        if (wait > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, Long.toString(wait))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("error", "rate_limited"));
        }
        return null;
    }

    private String clientAddress(HttpServletRequest request) {
        return ClientAddress.of(request, api.trustForwarded(), api.clientAddressHeader(),
                api.clientAddressSecret());
    }

    static ResponseEntity<Map<String, String>> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("error", code));
    }

    /** The address trimmed and lower-cased, or empty when it is not a plausible email address. */
    static Optional<String> normalise(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String email = raw.strip().toLowerCase(Locale.ROOT);
        if (email.length() > MAX_EMAIL_LENGTH || email.indexOf('@') > MAX_LOCAL_LENGTH
                || !EMAIL.matcher(email).matches()) {
            return Optional.empty();
        }
        return Optional.of(email);
    }
}
