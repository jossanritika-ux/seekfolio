package design.seekfolio.accounts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.http.HttpServletResponse;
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

/**
 * The filter chain: no server-side HTTP session, no login form, no basic auth. The session cookie
 * signs a request in ({@link SessionAuthenticationFilter}), and {@link CsrfHeaderFilter} guards the
 * requests that change state.
 *
 * <ul>
 *   <li>{@code /api/auth/**}: open (sign-in has to be reachable without a session).</li>
 *   <li>{@code /api/jobs/**} and {@code /api/hunter}: open as before; the jobs API is put behind a
 *       sign-in in a later step, by moving it below the rule that follows.</li>
 *   <li>every other {@code /api/**}: a signed-in session, else 401 {@code {"error":"unauthenticated"}}.</li>
 *   <li>anything else (static files): open.</li>
 * </ul>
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
    SecurityFilterChain filterChain(HttpSecurity http, SessionService sessions) throws Exception {
        http.authorizeHttpRequests(requests -> requests
                        .requestMatchers("/api/auth/**").permitAll()
                        .requestMatchers("/api/jobs/**", "/api/hunter").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())
                .addFilterBefore(new SessionAuthenticationFilter(sessions), UsernamePasswordAuthenticationFilter.class)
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
