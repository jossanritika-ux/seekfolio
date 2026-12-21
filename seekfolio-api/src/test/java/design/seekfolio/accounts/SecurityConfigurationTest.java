package design.seekfolio.accounts;

import design.seekfolio.jobs.CrawlStatusRepository;
import design.seekfolio.jobs.JobRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The security chain without a database: Spring Security adds no default login or generated password,
 * an anonymous request is not asked for a CSRF header (it has no session cookie to ride on; a rejected
 * POST would be 403, an anonymous one is 401, and a signed-in one that passes the filters reaches the
 * router, which has no POST on {@code /api/jobs} and says 405), and everything under {@code /api} but
 * sign-in needs a session, the jobs API and the contacts proxy included. Accounts are in memory
 * ({@link TestSessions.InMemoryAccounts}). What needs the database is in {@code AuthFlowIT},
 * {@code AuthSecurityIT} and {@code JobsApiProtectionIT}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestSessions.InMemoryAccounts.class)
class SecurityConfigurationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserDetailsService users;

    @Autowired
    private ApplicationContext context;

    @MockitoBean
    private JobRepository jobs;

    @MockitoBean
    private CrawlStatusRepository statuses;

    /** The jobs API reports the registry's board count; there is no database here. */
    @MockitoBean
    private design.seekfolio.ingest.BoardRegistry boards;

    @Test
    void aPostIsNotRefusedForWantOfACsrfToken() throws Exception {
        // Anonymous: no cookie to ride on, so no CSRF header is asked for (403 would say it was); the
        // session rule answers instead.
        mvc.perform(post("/api/jobs")).andExpect(status().isUnauthorized());
        // Signed in with the header: the router answers, and it has no POST on /api/jobs.
        Cookie session = TestSessions.signedIn(context, "reader@example.com");
        String csrf = SessionService.csrfToken(session.getValue());
        mvc.perform(post("/api/jobs").cookie(session).header("X-SeekFolio-CSRF", csrf))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void anAnonymousRequestForAnythingElseUnderApiIs401() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"error\":\"unauthenticated\"}", true));
        mvc.perform(get("/api/me/state")).andExpect(status().isUnauthorized());
    }

    @Test
    void theJobsApiAndTheContactsProxyNeedASession() throws Exception {
        for (String path : new String[] {"/api/jobs", "/api/jobs/gh-figma-1", "/api/hunter"}) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(content().json("{\"error\":\"unauthenticated\"}", true));
        }
        mvc.perform(get("/api/jobs/{id}", "not an id!")).andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"error\":\"unauthenticated\"}", true));
    }

    @Test
    void aSessionOpensTheJobsApi() throws Exception {
        mvc.perform(get("/api/jobs").cookie(TestSessions.signedIn(context, "reader@example.com")))
                .andExpect(status().isOk());
    }

    @Test
    void aCookieUnderTheOtherCookieNameIsNoSession() throws Exception {
        Cookie signedIn = TestSessions.signedIn(context, "reader@example.com");
        String other = signedIn.getName().equals(SessionCookies.HOST_NAME) ? SessionCookies.PLAIN_NAME : SessionCookies.HOST_NAME;

        mvc.perform(get("/api/jobs").cookie(new Cookie(other, signedIn.getValue()))).andExpect(status().isUnauthorized());
    }

    @Test
    void theDeveloperSignInDoesNotExistWhileItsSwitchIsOff() throws Exception {
        mvc.perform(post("/api/auth/dev").contentType("application/json").content("{\"email\":\"dev@example.com\"}"))
                .andExpect(status().isNotFound())
                .andExpect(header().doesNotExist("Set-Cookie"));
        assertThat(context.getBeansOfType(DevSignInController.class)).isEmpty();
    }

    @Test
    void thereIsNoGeneratedDefaultUser() {
        assertThat(users).isNotNull();
        assertThatThrownBy(() -> users.loadUserByUsername("user")).isInstanceOf(UsernameNotFoundException.class);
    }
}
