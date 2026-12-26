package design.seekfolio.security;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import design.seekfolio.jobs.ApiProperties;
import design.seekfolio.jobs.CrawlStatus;
import design.seekfolio.jobs.CrawlStatusRepository;
import design.seekfolio.jobs.JobApiController;
import design.seekfolio.jobs.JobRepository;
import design.seekfolio.shared.ApiErrorAdvice;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * An error response says that something went wrong and nothing about why: no stack trace, no class
 * name, no SQL, no datasource address or credential. The driver's message is the carrier of all of
 * those, so each test makes the store fail with a message full of them.
 */
class ErrorResponseHygieneTest {

    private static final String LEAK = "FATAL: password authentication failed for user seekfolio, "
            + "jdbc:postgresql://db.internal:5432/seekfolio?password=CANARY-DBPW-9a1f "
            + "SQL: SELECT description_text FROM job WHERE title = 'CANARY-ROW-4410'";

    private final JobRepository jobs = mock(JobRepository.class);
    private final CrawlStatusRepository statuses = mock(CrawlStatusRepository.class);

    private MockMvc mvc() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-19T22:20:00Z"), ZoneOffset.UTC);
        JobApiController controller = new JobApiController(jobs, statuses,
                new ApiProperties(null, false, null, null, null, null), clock);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ApiErrorAdvice()).build();
    }

    private static void assertNothingInternalIn(String text) {
        for (String forbidden : List.of("CANARY", "FATAL", "password", "jdbc:", "SELECT", "db.internal",
                "Exception", "at design.", "at org.", "at java.", "\tat ")) {
            assertThat(text).as("must not contain '%s'", forbidden).doesNotContain(forbidden);
        }
    }

    @Test
    void aFailingStoreWithNothingToFallBackOnAnswersWithAFixedBody() throws Exception {
        when(statuses.find()).thenThrow(new DataAccessResourceFailureException(LEAK, new RuntimeException(LEAK)));
        try (LogCapture logs = new LogCapture("design.seekfolio")) {
            MvcResult result = mvc().perform(get("/api/jobs")).andReturn();

            assertThat(result.getResponse().getStatus()).isEqualTo(500);
            assertThat(result.getResponse().getContentType()).startsWith("application/json");
            assertThat(result.getResponse().getContentAsString()).isEqualTo("{\"error\":\"internal_error\"}");
            result.getResponse().getHeaderNames().forEach(name ->
                    assertNothingInternalIn(String.valueOf(result.getResponse().getHeaders(name))));

            assertThat(logs.events()).as("the failure is logged").isNotEmpty();
            assertThat(logs.text()).contains("DataAccessResourceFailureException");
            assertNothingInternalIn(logs.text().replace("DataAccessResourceFailureException", ""));
            assertThat(logs.events()).as("no stack trace is logged")
                    .allSatisfy(event -> assertThat(event.getThrowableProxy()).isNull());
        }
    }

    @Test
    void aStoreThatFailsAfterAGoodReadKeepsServingTheLastGoodBodyAndLogsNoDetail() throws Exception {
        when(statuses.find()).thenReturn(Optional.of(new CrawlStatus(Instant.parse("2026-12-19T22:14:03Z"), List.of())));
        when(jobs.findAllOpen()).thenReturn(List.of());
        MockMvc mvc = mvc();
        String good = mvc.perform(get("/api/jobs")).andReturn().getResponse().getContentAsString();
        assertThat(good).contains("\"jobs\":[]");

        when(statuses.find()).thenThrow(new DataAccessResourceFailureException(LEAK));
        try (LogCapture logs = new LogCapture("design.seekfolio")) {
            MvcResult result = mvc.perform(get("/api/jobs")).andReturn();

            assertThat(result.getResponse().getStatus()).isEqualTo(200);
            assertThat(result.getResponse().getContentAsString()).isEqualTo(good);
            assertThat(logs.text()).contains("serving the last good response");
            assertNothingInternalIn(logs.text().replace("DataAccessResourceFailureException", ""));
        }
    }

    @Test
    void aFrameworkFailureKeepsItsOwnStatusAndStillRevealsNothing() throws Exception {
        MvcResult result = mvc().perform(post("/api/jobs")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(405);
        assertNothingInternalIn(result.getResponse().getContentAsString());
    }
}
