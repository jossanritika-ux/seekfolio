package design.seekfolio.accounts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Google sign-in: the OpenID Connect authorization-code flow with {@code state}, {@code nonce} and PKCE,
 * run by Spring Security's {@code oauth2Login} and ended by this class, which starts <em>our own</em>
 * session and cookie (never an HTTP session; the chain is stateless).
 *
 * <ul>
 *   <li>{@code GET /api/auth/google} redirects to Google.</li>
 *   <li>{@code GET /api/auth/google/callback} checks {@code state}, swaps the code (with the PKCE
 *       verifier) for the ID token, and checks its signature (Google's published keys), issuer,
 *       audience, expiry and {@code nonce}. Any failure ends in a redirect to {@code /?login=failed},
 *       with no session and nothing about the cause in the answer.</li>
 *   <li>Only the ID token is used: no user-info call, and the access token is thrown away.</li>
 *   <li>The account is found by Google's stable {@code sub}, or else linked by the <em>verified</em> email
 *       address ({@link UserRepository#linkOrCreate}); an address Google does not vouch for
 *       ({@code email_verified} not true) signs nobody in.</li>
 * </ul>
 *
 * <p>The bean exists only when Google sign-in is configured ({@link GoogleSignInEnabled}); otherwise
 * {@link GoogleSignInOff} answers 404. Google's endpoints are found by its discovery document, at the
 * first sign-in and not at start-up, so a Google outage never stops the application from starting.
 */
@Component
@ConditionalOnWebApplication
@Conditional(GoogleSignInEnabled.class)
class GoogleSignInHandler implements AuthenticationSuccessHandler, AuthenticationFailureHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GoogleSignInHandler.class);

    static final String REGISTRATION_ID = "google";
    static final String START_PATH = "/api/auth/google";
    static final String CALLBACK_PATH = "/api/auth/google/callback";
    /** Longest a person may take at Google's sign-in page. */
    static final Duration PENDING_LIFETIME = Duration.ofMinutes(10);
    /** Most sign-ins in flight at once; beyond it the oldest is forgotten. */
    static final int MAX_PENDING = 10_000;

    private final GoogleSignInProperties google;
    private final AccountsProperties properties;
    private final UserRepository users;
    private final SessionService sessions;
    private final Clock clock;
    private final DiscoveredRegistration registrations;
    private final PendingRequests pending;

    GoogleSignInHandler(GoogleSignInProperties google, AccountsProperties properties, UserRepository users,
            SessionService sessions, Clock clock) {
        this.google = google;
        this.properties = properties;
        this.users = users;
        this.sessions = sessions;
        this.clock = clock;
        this.registrations = new DiscoveredRegistration();
        this.pending = new PendingRequests(clock, properties.session().secureCookie());
    }

    /** Adds the Google sign-in to the filter chain. */
    void configure(HttpSecurity http) throws Exception {
        DefaultOAuth2AuthorizationRequestResolver resolver = new DefaultOAuth2AuthorizationRequestResolver(registrations, "/api/auth");
        // PKCE for a client that has a secret too (Spring adds it by itself only for a public client).
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        http.oauth2Login(login -> login
                .clientRegistrationRepository(registrations)
                .authorizedClientRepository(new DiscardAuthorizedClients())
                // A page of our own, so Spring does not generate its /login page.
                .loginPage("/")
                .authorizationEndpoint(endpoint -> endpoint
                        .authorizationRequestResolver(new StartOnly(resolver))
                        .authorizationRequestRepository(pending))
                .redirectionEndpoint(redirect -> redirect.baseUri(CALLBACK_PATH))
                .userInfoEndpoint(info -> info.oidcUserService(request ->
                        new DefaultOidcUser(List.of(), request.getIdToken(), "sub")))
                .successHandler(this)
                .failureHandler(this));
        http.addFilterBefore(new DiscoveryGuard(), OAuth2AuthorizationRequestRedirectFilter.class);
    }

    /** Forgets Google's discovery document, so the next sign-in reads it again (a test uses this). */
    void forgetDiscovery() {
        registrations.forget();
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException {
        Optional<UserId> user = signedInUser(authentication);
        if (user.isEmpty()) {
            redirect(response, "/?login=failed");
            return;
        }
        // Whatever session the browser held before is ended and the new one has a fresh id.
        String old = SessionCookies.valueOf(request, properties.session().secureCookie());
        if (old != null) {
            sessions.revoke(old);
        }
        SessionService.SessionCookie session = sessions.create(user.get(), request.getHeader(HttpHeaders.USER_AGENT));
        response.addHeader(HttpHeaders.SET_COOKIE, SessionCookies.set(session, clock.instant(), properties.session().secureCookie()));
        redirect(response, "/?app");
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException {
        // The error code only: a message can carry what Google sent.
        String code = exception instanceof OAuth2AuthenticationException oauth && oauth.getError() != null
                ? oauth.getError().getErrorCode() : exception.getClass().getSimpleName();
        LOG.info("google sign-in refused: {}", code);
        redirect(response, "/?login=failed");
    }

    /** The user to sign in, or empty when Google's answer does not vouch for an address. */
    private Optional<UserId> signedInUser(Authentication authentication) {
        if (!(authentication instanceof OAuth2AuthenticationToken token) || !(token.getPrincipal() instanceof OidcUser oidc)) {
            return Optional.empty();
        }
        String subject = oidc.getSubject();
        Optional<String> email = AuthController.normalise(oidc.getEmail());
        if (subject == null || subject.isBlank() || email.isEmpty() || !Boolean.TRUE.equals(oidc.getEmailVerified())) {
            LOG.info("google sign-in refused: no verified email address");
            return Optional.empty();
        }
        try {
            return Optional.of(users.linkOrCreate("google", subject, email.get()));
        } catch (AccountException e) {
            LOG.info("google sign-in refused: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /** A redirect that keeps the answer out of caches and Referer headers; it never carries a reason. */
    private static void redirect(HttpServletResponse response, String location) {
        response.setStatus(HttpServletResponse.SC_FOUND);
        response.setHeader(HttpHeaders.LOCATION, location);
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    /** Google's client registration, built from its discovery document the first time it is needed. */
    private final class DiscoveredRegistration implements ClientRegistrationRepository {

        private volatile ClientRegistration registration;

        synchronized void forget() {
            registration = null;
        }

        @Override
        public ClientRegistration findByRegistrationId(String registrationId) {
            if (!REGISTRATION_ID.equals(registrationId)) {
                return null;
            }
            ClientRegistration known = registration;
            if (known == null) {
                synchronized (this) {
                    if (registration == null) {
                        registration = ClientRegistrations.fromIssuerLocation(google.issuer())
                                .registrationId(REGISTRATION_ID)
                                .clientId(google.clientId())
                                .clientSecret(google.clientSecret())
                                .scope("openid", "email")
                                .redirectUri(properties.publicBaseUrl() + CALLBACK_PATH)
                                .build();
                    }
                    known = registration;
                }
            }
            return known;
        }
    }

    /**
     * Before the redirect to Google: if Google's discovery document cannot be read (Google down, or the
     * network), the person goes back to the site with {@code /?login=failed} and not to a 500 page.
     */
    private final class DiscoveryGuard extends OncePerRequestFilter {

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return !START_PATH.equals(request.getRequestURI());
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            try {
                registrations.findByRegistrationId(REGISTRATION_ID);
            } catch (RuntimeException e) {
                // The class only: the message can carry a URL.
                LOG.warn("google sign-in unavailable: discovery failed ({})", e.getClass().getSimpleName());
                redirect(response, "/?login=failed");
                return;
            }
            chain.doFilter(request, response);
        }
    }

    /** Answers only {@code GET /api/auth/google}: the other paths under {@code /api/auth} are not ours. */
    private record StartOnly(OAuth2AuthorizationRequestResolver delegate) implements OAuth2AuthorizationRequestResolver {

        @Override
        public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
            return START_PATH.equals(request.getRequestURI()) ? delegate.resolve(request, REGISTRATION_ID) : null;
        }

        @Override
        public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
            return resolve(request);
        }
    }

    /** We keep neither Google's access token nor a refresh token: the ID token is all the sign-in needs. */
    private static final class DiscardAuthorizedClients implements OAuth2AuthorizedClientRepository {

        @Override
        public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String clientRegistrationId,
                Authentication principal, HttpServletRequest request) {
            return null;
        }

        @Override
        public void saveAuthorizedClient(OAuth2AuthorizedClient authorizedClient, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) {
        }

        @Override
        public void removeAuthorizedClient(String clientRegistrationId, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) {
        }
    }

    /**
     * The sign-ins that have left for Google and not yet come back, kept in memory (a restart only makes
     * a person start again) and not in an HTTP session. The browser holds a cookie with the same
     * {@code state} as the request: a callback whose cookie is missing or different belongs to a sign-in
     * this browser did not start, and finds nothing. A request is used once and expires.
     */
    static final class PendingRequests implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

        private record Pending(OAuth2AuthorizationRequest request, Instant expiresAt) {
        }

        private final Map<String, Pending> byState = new ConcurrentHashMap<>();
        private final Clock clock;
        private final boolean secure;

        PendingRequests(Clock clock, boolean secure) {
            this.clock = clock;
            this.secure = secure;
        }

        static String cookieName(boolean secure) {
            return secure ? "__Host-google-state" : "seekfolio_google_state";
        }

        @Override
        public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
            String state = request.getParameter("state");
            String bound = cookieValue(request);
            if (state == null || bound == null
                    || !MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8), bound.getBytes(StandardCharsets.UTF_8))) {
                return null;
            }
            Pending found = byState.get(state);
            return found != null && found.expiresAt.isAfter(clock.instant()) ? found.request : null;
        }

        @Override
        public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest,
                HttpServletRequest request, HttpServletResponse response) {
            if (authorizationRequest == null) {
                return;
            }
            Instant now = clock.instant();
            byState.values().removeIf(p -> !p.expiresAt.isAfter(now));
            while (byState.size() >= MAX_PENDING) {
                byState.entrySet().stream().min(Comparator.comparing(e -> e.getValue().expiresAt))
                        .ifPresent(oldest -> byState.remove(oldest.getKey()));
            }
            byState.put(authorizationRequest.getState(), new Pending(authorizationRequest, now.plus(PENDING_LIFETIME)));
            response.addHeader(HttpHeaders.SET_COOKIE, cookie(authorizationRequest.getState(), PENDING_LIFETIME).toString());
        }

        @Override
        public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request, HttpServletResponse response) {
            OAuth2AuthorizationRequest found = loadAuthorizationRequest(request);
            String state = request.getParameter("state");
            if (found != null && state != null) {
                byState.remove(state);
            }
            if (cookieValue(request) != null) {
                response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
            }
            return found;
        }

        int size() {
            return byState.size();
        }

        private String cookieValue(HttpServletRequest request) {
            if (request.getCookies() == null) {
                return null;
            }
            String name = cookieName(secure);
            for (Cookie cookie : request.getCookies()) {
                if (name.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
            return null;
        }

        private ResponseCookie cookie(String value, Duration maxAge) {
            // Lax: Google's answer is a top-level GET navigation, which carries a Lax cookie.
            return ResponseCookie.from(cookieName(secure), value)
                    .path("/").httpOnly(true).secure(secure).sameSite("Lax").maxAge(maxAge).build();
        }
    }
}
