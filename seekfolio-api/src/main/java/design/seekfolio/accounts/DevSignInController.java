package design.seekfolio.accounts;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/auth/dev {"email": "..."}}: signs that address in at once, with no email, for local
 * demos and tests. The bean exists only when {@code seekfolio.accounts.dev-sign-in-enabled} is true
 * (off by default; {@code ProdAccountsGuard} refuses to start {@code prod} with it on); when it is off
 * there is no such endpoint and {@link DevSignInOff} answers 404.
 */
@RestController
@ConditionalOnWebApplication
@ConditionalOnProperty(prefix = "seekfolio.accounts", name = "dev-sign-in-enabled", havingValue = "true")
@RequestMapping("/api/auth/dev")
class DevSignInController {

    private static final Logger LOG = LoggerFactory.getLogger(DevSignInController.class);

    private final UserRepository users;
    private final SessionService sessions;
    private final AccountsProperties properties;
    private final Clock clock;

    DevSignInController(UserRepository users, SessionService sessions, AccountsProperties properties, Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.properties = properties;
        this.clock = clock;
        LOG.warn("developer sign-in is ON: anyone who can reach POST /api/auth/dev can sign in as any address");
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, String>> signIn(HttpServletRequest request, @RequestBody AuthController.EmailRequest body) {
        Optional<String> email = AuthController.normalise(body.email());
        if (email.isEmpty()) {
            return AuthController.error(HttpStatus.BAD_REQUEST, "bad_email");
        }
        Optional<UserId> user = users.findOrCreateVerifiedUser(email.get(), clock.instant());
        if (user.isEmpty()) {
            return AuthController.error(HttpStatus.FORBIDDEN, "forbidden");
        }
        SessionService.SessionCookie session = sessions.create(user.get(), request.getHeader(HttpHeaders.USER_AGENT));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, SessionCookies.set(session, clock.instant(), properties.session().secureCookie()))
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("status", "signed_in"));
    }
}
