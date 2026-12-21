package design.seekfolio.security;

import design.seekfolio.accounts.TestSessions;
import design.seekfolio.jobs.CrawlStatusRepository;
import design.seekfolio.jobs.JobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The real application context, not a hand-built one: the advice is registered and the config is on. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestSessions.InMemoryAccounts.class)
class ErrorAdviceWiringTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private Environment environment;

    @MockitoBean
    private JobRepository jobs;

    @MockitoBean
    private CrawlStatusRepository statuses;

    @Test
    void anUnhandledFailureInTheRealApplicationIsTheFixedBody() throws Exception {
        when(statuses.find()).thenThrow(new DataAccessResourceFailureException("jdbc:postgresql://db.internal/x?password=CANARY"));

        try (LogCapture logs = new LogCapture()) { // levels as the application configures them
            mvc.perform(get("/api/jobs").cookie(TestSessions.signedIn(context, "reader@example.com")))
                    .andExpect(status().isInternalServerError())
                    .andExpect(content().json("{\"error\":\"internal_error\"}", true));

            assertThat(logs.text()).contains("request failed").doesNotContain("CANARY", "password", "jdbc:");
        }
    }

    /**
     * DispatcherServlet's DEBUG line "Resolved [exception]" prints the exception's message, which is
     * the driver's. It is pinned to INFO so that raising the root level cannot switch it on.
     */
    @Test
    void theDispatcherLogLineThatPrintsExceptionMessagesIsPinnedOff() {
        assertThat(environment.getProperty("logging.level.org.springframework.web.servlet.DispatcherServlet"))
                .isEqualTo("INFO");
    }

    @Test
    void bootsOwnErrorPageIsToldToIncludeNothing() {
        assertThat(environment.getProperty("server.error.include-message")).isEqualTo("never");
        assertThat(environment.getProperty("server.error.include-stacktrace")).isEqualTo("never");
        assertThat(environment.getProperty("server.error.include-binding-errors")).isEqualTo("never");
        assertThat(environment.getProperty("server.error.include-exception")).isEqualTo("false");
    }
}
