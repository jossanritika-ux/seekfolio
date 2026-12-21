package design.seekfolio.security;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.jobs.CrawlStatus;
import design.seekfolio.jobs.CrawlStatusRepository;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobRepository;
import design.seekfolio.jobs.PostedPrecision;
import design.seekfolio.accounts.TestSessions;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The application's real logging configuration, with someone raising the Spring loggers to DEBUG as
 * they would to chase a problem. Spring Web prints response bodies at that level unless
 * {@code application.yml} pins the loggers that do it, so this is where contact data and posting
 * text would leak. The capture raises {@code org.springframework} itself; the pins are more specific
 * and win.
 */
@SpringBootTest(properties = {
        "seekfolio.contacts.enabled=true",
        "seekfolio.contacts.hunter-api-key=CANARY-HUNTERKEY-0b7d"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestSessions.InMemoryAccounts.class)
class ConfiguredLoggingTest {

    private static final String EMAIL = "canary-contact-8e21@figma.com";
    private static final String DESCRIPTION = "CANARY-DESC-7f3a an unmistakable sentence about the role";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ApplicationContext context;

    @MockitoBean
    private PoliteHttpClient http;

    @MockitoBean
    private JobRepository jobs;

    @MockitoBean
    private CrawlStatusRepository statuses;

    /** The jobs API reports the registry's board count; there is no database here. */
    @MockitoBean
    private design.seekfolio.ingest.BoardRegistry boards;

    @Test
    void aHunterAnswerServedToTheCallerIsNotInTheLogsEvenAtDebug() throws Exception {
        when(http.getBody(anyString(), eq(PoliteHttpClient.ResponseKind.DETAIL))).thenReturn("{\"data\":{\"emails\":[{\"value\":\"" + EMAIL + "\","
                + "\"type\":\"personal\",\"first_name\":\"Canary\",\"last_name\":\"Personname\","
                + "\"position\":\"Head of Design\",\"verification\":{\"status\":\"valid\"}}]}}");

        try (LogCapture logs = new LogCapture("org.springframework", "design.seekfolio")) {
            String body = mvc.perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1")
                            .cookie(TestSessions.signedIn(context, "reader@example.com")))
                    .andReturn().getResponse().getContentAsString();

            assertThat(body).as("the caller does get the contact").contains(EMAIL);
            assertThat(logs.events()).as("the capture is live").isNotEmpty();
            assertThat(logs.text()).doesNotContain(EMAIL, "Personname", "Head of Design", "CANARY-HUNTERKEY");
        }
    }

    @Test
    void postingTextServedByTheJobApiIsNotInTheLogsEvenAtDebug() throws Exception {
        Instant at = Instant.parse("2026-12-19T22:14:03Z");
        when(statuses.find()).thenReturn(Optional.of(new CrawlStatus(at, List.of())));
        when(jobs.findAllOpen()).thenReturn(List.of(Job.of("gh-acme-1", "greenhouse:acme", "1", "Acme",
                "Product Designer CANARY-TITLE-91bc", "CANARY-LOC-55d0", "remote", false, null, at,
                PostedPrecision.TIMESTAMP, "https://example.com/1", DESCRIPTION, null, at, at, at, null)));
        when(jobs.findOpenText("gh-acme-1")).thenReturn(Optional.of(DESCRIPTION));

        try (LogCapture logs = new LogCapture("org.springframework", "design.seekfolio")) {
            Cookie session = TestSessions.signedIn(context, "reader@example.com");
            String body = mvc.perform(get("/api/jobs").cookie(session)).andReturn().getResponse().getContentAsString();

            String text = mvc.perform(get("/api/jobs/gh-acme-1").cookie(session)).andReturn().getResponse().getContentAsString();

            assertThat(body).as("the caller does get the posting").contains("CANARY-TITLE-91bc");
            assertThat(text).as("and its text from the text endpoint").contains("CANARY-DESC-7f3a");
            assertThat(logs.events()).as("the capture is live").isNotEmpty();
            assertThat(logs.text()).doesNotContain("CANARY-DESC", "CANARY-TITLE", "CANARY-LOC");
        }
    }
}
