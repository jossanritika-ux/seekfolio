package design.seekfolio.accounts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import design.seekfolio.shared.BodyLimitProperties;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsUtils;

/**
 * The filter chain: no server-side HTTP session, no login form, no basic auth. The session cookie
 * signs a request in ({@link SessionAuthenticationFilter}), and {@link CsrfHeaderFilter} guards the
 * requests that change state. Ahead of both, {@link RequestBodyLimitFilter} refuses a body over
 * {@code seekfolio.api.body.max-size} before anything reads or parses it.
 *
 * <ul>
 *   <li>{@code /api/auth/**}: open (sign-in has to be reachable without a session).</li>
 *   <li>{@code /api/alerts/unsubscribe}: open (it is opened from a mail client; the signed token in the
 *       link is the credential).</li>
 *   <li>a CORS preflight ({@code OPTIONS} with {@code Origin} and {@code Access-Control-Request-Method}):
 *       open, as it was; it carries no cookie and the controller's own CORS rules answer it.</li>
 *   <li>every other {@code /api/**}, the jobs API ({@code /api/jobs}, {@code /api/jobs/{id}}) and the paid
 *       contacts proxy ({@code /api/hunter}) included: a signed-in session, else 401
 *       {@code {"error":"unauthenticated"}}. The check runs before the controller, so an id in the
 *       path is never looked at for an anonymous caller and cannot be probed.</li>
 *   <li>anything else (static files): open.</li>
 * </ul>
 *
 * <p>Google sign-in ({@link GoogleSignInHandler}) joins the chain only when it is configured.
 *
 * <p>Web only: a crawl process (no web server) has no {@code HttpSecurity}.
 *
 * <p>The empty {@link UserDetailsService} stops Boot from creating a default user with a generated
 * password, which it would print to the log.
 */
@Configuration
@ConditionalOnWebApplication
class SecurityConfiguration {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, SessionService sessions, AccountsProperties properties,
            BodyLimitProperties bodyLimit, ObjectProvider<GoogleSignInHandler> google) throws Exception {
        http.authorizeHttpRequests(requests -> requests
                        .requestMatchers("/api/auth/**").permitAll()
                        .requestMatchers("/api/alerts/unsubscribe").permitAll()
                        .requestMatchers(CorsUtils::isPreFlightRequest).permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())
                .addFilterBefore(new SessionAuthenticationFilter(sessions, properties.session().secureCookie()), UsernamePasswordAuthenticationFilter.class)
                // First of the three: a body over the cap is refused before a session is looked for and long
                // before Jackson is handed anything (see RequestBodyLimitFilter).
                .addFilterBefore(new RequestBodyLimitFilter(bodyLimit.maxSize().toBytes()), SessionAuthenticationFilter.class)
                .addFilterAfter(new CsrfHeaderFilter(), SessionAuthenticationFilter.class)
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint((request, response, e) -> writeError(response, 401, "unauthenticated"))
                        .accessDeniedHandler((request, response, e) -> writeError(response, 403, "forbidden")))
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(cache -> cache.disable())
                .sessionManagement(managed -> managed.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        // Present only when Google sign-in is configured.
        GoogleSignInHandler googleSignIn = google.getIfAvailable();
        if (googleSignIn != null) {
            googleSignIn.configure(http);
        }
        return http.build();
    }

    @Bean
    UserDetailsService noUsers() {
        return new InMemoryUserDetailsManager();
    }

    /** The API's error shape: {@code {"error":"<code>"}} with a fixed code, never a message. */
    static void writeError(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"error\":\"" + code + "\"}");
    }
}
