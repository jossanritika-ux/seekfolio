package design.seekfolio.accounts;

import design.seekfolio.jobs.CrawlStatusRepository;
import design.seekfolio.jobs.JobRepository;
import org.junit.jupiter.api.Test;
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
 * POST would be 403, one that passes the filters reaches the router, which has no POST on
 * {@code /api/jobs} and says 405), the jobs API is open as before, and the rest of {@code /api} needs a
 * session. What needs a session or a database is in {@code AuthFlowIT} and {@code AuthSecurityIT}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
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

    @Test
    void aPostIsNotRefusedForWantOfACsrfToken() throws Exception {
        mvc.perform(post("/api/jobs")).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void anAnonymousRequestForAnythingElseUnderApiIs401() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"error\":\"unauthenticated\"}", true));
        mvc.perform(get("/api/me/state")).andExpect(status().isUnauthorized());
    }

    @Test
    void theJobsApiIsStillOpenToAnAnonymousReader() throws Exception {
        mvc.perform(get("/api/jobs")).andExpect(status().isOk());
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
