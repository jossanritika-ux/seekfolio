package design.seekfolio.accounts;

import java.nio.charset.StandardCharsets;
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
 * renders the page that asks the person to confirm, {@code POST /api/auth/email/verify} spends the token
 * and starts the session, {@code POST /api/auth/logout} ends it.
 *
 * <p>The split matters twice over. A {@code SameSite=Lax} cookie travels on a top-level {@code GET}, so
 * while the {@code GET} spent the token an attacker could have a victim open the attacker's own link and
 * silently become signed in as the attacker, with everything uploaded afterwards readable by them; and
 * corporate mail scanners follow every link in a message, which spent the one-time token before the
 * person ever clicked. Now the {@code GET} only renders {@link SignInConfirmPage}, whose plain
 * {@code <form>} — no script, so it works with JavaScript off — is what posts the token back.
 * {@link CsrfHeaderFilter} cannot guard that form (its header needs script), so the {@code POST} is
 * exempt there and guarded by {@link SameOrigin} instead, on top of the token's own single use and
 * 15-minute life.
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

    /**
     * The page the emailed link opens. A {@code GET} spends nothing: it looks the token up read-only and
     * renders either the confirm page, whose only control is a plain form that posts back here, or the one
     * neutral "no longer works" page. A mail scanner that follows the link therefore costs nothing, and a
     * link opened from another site cannot sign this browser into anybody's account.
     */
    @GetMapping("/email/verify")
    ResponseEntity<?> confirm(HttpServletRequest request, @RequestParam(value = "token", required = false) String token) {
        ResponseEntity<Map<String, String>> limited = limited(request);
        if (limited != null) {
            return limited;
        }
        Optional<String> address = tokens.maskedAddressFor(token);
        String html = address
                .map(masked -> SignInConfirmPage.confirm(token, masked, tokens.lifetime().toMinutes()))
                .orElseGet(SignInConfirmPage::expired);
        return page(html);
    }

    /** The confirm page's button. This, and only this, spends the token and starts the session. */
    @PostMapping("/email/verify")
    ResponseEntity<?> verify(HttpServletRequest request, @RequestParam(value = "token", required = false) String token) {
        ResponseEntity<Map<String, String>> limited = limited(request);
        if (limited != null) {
            return limited;
        }
        if (!SameOrigin.started(request, properties.publicBaseUrl())) {
            return error(HttpStatus.FORBIDDEN, "csrf");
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
        // "?app": a browser with no signed-in hint yet would otherwise flash the sign-in page (see app.js).
        return redirect("/?app")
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

    /**
     * One of the sign-in pages. The token is in the markup, so: never cached, never a referrer, never
     * framed, and its own content policy. No {@code script-src} is granted at all — neither page has a
     * script and neither may gain one — and {@code form-action 'self'} is what lets the confirm button
     * work, since the site-wide policy says {@code 'none'}.
     *
     * <p>This header is not the only one that reaches the browser: both the deployed front of the site
     * (Cloudflare Pages, which serves this API through {@code functions/api/}) and the local reverse proxy
     * can set a policy over the top of it, so {@code seekfolio-site/_headers} and the {@code Caddyfile}
     * each carry the same exception for this one path. {@code tools/signin-confirm-csp.test.mjs} keeps the
     * three in step; change one and change all three.
     */
    private static ResponseEntity<String> page(String html) {
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Frame-Options", "DENY")
                .header("Content-Security-Policy", "default-src 'none'; img-src 'self'; "
                        + "style-src 'self' https://fonts.googleapis.com; font-src https://fonts.gstatic.com; "
                        + "form-action 'self'; base-uri 'none'; frame-ancestors 'none'")
                .body(html);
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
