package design.seekfolio.accounts;

import design.seekfolio.jobs.CrawlStatusRepository;
import design.seekfolio.jobs.JobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Adding Spring Security must not change the API yet: no default login, no generated password, no CSRF
 * rejection of a POST. (A rejected POST would be 403; one that passes the filters reaches the router,
 * which has no POST on {@code /api/jobs} and says 405.)
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityConfigurationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserDetailsService users;

    @MockitoBean
    private JobRepository jobs;

    @MockitoBean
    private CrawlStatusRepository statuses;

    @Test
    void aPostIsNotRefusedForWantOfACsrfToken() throws Exception {
        mvc.perform(post("/api/jobs")).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void thereIsNoGeneratedDefaultUser() {
        assertThat(users).isNotNull();
        assertThatThrownBy(() -> users.loadUserByUsername("user")).isInstanceOf(UsernameNotFoundException.class);
    }
}
