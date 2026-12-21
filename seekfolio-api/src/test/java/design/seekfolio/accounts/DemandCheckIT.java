package design.seekfolio.accounts;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import design.seekfolio.jobs.JobRepository;
import design.seekfolio.shared.CrawlRequests;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Saving confirmed fit rules over the real application: when a crawl request is asked for, and when not. */
class DemandCheckIT extends StateIntegrationTest {

    private static final String RULES = "{\"titles\":{\"Product Designer\":true,\"UX Designer\":false},"
            + "\"country\":\"US\",\"region\":\"\",\"city\":\"\",\"salary\":\"$150,000\",\"level\":\"Senior\"%s}";

    @Autowired
    private JobRepository jobs;

    @Autowired
    private CrawlRequests requests;

    @BeforeEach
    void noJobs() {
        jdbc.getJdbcTemplate().update("DELETE FROM job");
    }

    private int enqueued() {
        return jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM crawl_request", Integer.class);
    }

    /** The worker has done with the latest request, {@code hoursAgo} hours ago. */
    private void finishRequests(int hoursAgo) {
        jdbc.getJdbcTemplate().update("UPDATE crawl_request SET status = 'DONE', "
                + "finished_at = ? WHERE created_at = (SELECT max(created_at) FROM crawl_request)",
                java.sql.Timestamp.from(clock.instant().minus(java.time.Duration.ofHours(hoursAgo))));
    }

    private void store(int count) {
        jobs.upsertAll(IntStream.range(0, count)
                .mapToObj(i -> AlertJobs.job().id("gh-acme-" + i).title("Product Designer " + i).build()).toList());
    }

    private static String rules(String extra) {
        return RULES.formatted(extra);
    }

    private Caller save(String email, String body) throws Exception {
        Caller ann = caller(email);
        mvc.perform(putAs(ann, "/api/me/state/fit-rules", body)).andExpect(status().isOk());
        return ann;
    }

    private java.util.UUID idOf(String email) {
        return jdbc.getJdbcTemplate().queryForObject("SELECT id FROM users WHERE email = ?", java.util.UUID.class, email);
    }

    @Test
    void fourMatchingJobsQueueARequestAndFiveDoNot() throws Exception {
        store(4);
        int before = enqueued();
        save("ann@example.com", rules(",\"confirmed\":true"));
        assertThat(enqueued()).isEqualTo(before + 1);
        assertThat(requests.statusOf(idOf("ann@example.com"))).isPresent();

        store(5);
        save("bob@example.com", rules(",\"confirmed\":true"));
        assertThat(enqueued()).isEqualTo(before + 1);
        assertThat(requests.statusOf(idOf("bob@example.com"))).isEmpty();
    }

    @Test
    void unconfirmedRulesNeverQueue() throws Exception {
        int before = enqueued();
        save("ann@example.com", rules(",\"confirmed\":false"));
        save("bob@example.com", rules(""));
        assertThat(enqueued()).isEqualTo(before);
    }

    @Test
    void aSaveThatSaysNothingKeepsTheStoredConfirmationAndItReadsBack() throws Exception {
        Caller ann = save("ann@example.com", rules(",\"confirmed\":true"));
        mvc.perform(putAs(ann, "/api/me/state/fit-rules", rules(""))).andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmed").value(true));
        mvc.perform(getAs(ann, "/api/me/state")).andExpect(jsonPath("$.fitRules.confirmed").value(true));
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT confirmed FROM fit_rules", Boolean.class)).isTrue();
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT data::text FROM fit_rules", String.class))
                .doesNotContain("confirmed");

        mvc.perform(putAs(ann, "/api/me/state/fit-rules", rules(",\"confirmed\":false"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmed").value(false));
    }

    @Test
    void aConfirmedFlagThatIsNotABooleanIsRefused() throws Exception {
        Caller ann = caller("ann@example.com");
        mvc.perform(putAs(ann, "/api/me/state/fit-rules", rules(",\"confirmed\":\"yes\"")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void anUnrelatedRuleChangeDoesNotQueueASecondRequest() throws Exception {
        int before = enqueued();
        Caller ann = save("ann@example.com", rules(",\"confirmed\":true"));
        assertThat(enqueued()).isEqualTo(before + 1);

        mvc.perform(putAs(ann, "/api/me/state/fit-rules",
                rules(",\"confirmed\":true").replace("$150,000", "$90,000").replace("Senior", "Junior")))
                .andExpect(status().isOk());
        assertThat(enqueued()).isEqualTo(before + 1);
        finishRequests(1);

        mvc.perform(putAs(ann, "/api/me/state/fit-rules",
                rules(",\"confirmed\":true").replace("\"UX Designer\":false", "\"UX Designer\":true")))
                .andExpect(status().isOk());
        assertThat(enqueued()).isEqualTo(before + 2);
    }

    @Test
    void theSameDemandIsAskedForAgainADayAfterTheLastRequestFinished() throws Exception {
        Caller ann = save("ann@example.com", rules(",\"confirmed\":true"));
        finishRequests(23);
        mvc.perform(putAs(ann, "/api/me/state/fit-rules", rules(",\"confirmed\":true"))).andExpect(status().isOk());
        assertThat(enqueued()).as("finished 23 hours ago: not again").isEqualTo(1);

        finishRequests(25);
        mvc.perform(putAs(ann, "/api/me/state/fit-rules", rules(",\"confirmed\":true"))).andExpect(status().isOk());
        assertThat(enqueued()).as("finished 25 hours ago: a retry").isEqualTo(2);
    }

    @Test
    void anUnknownShapeIsNotQueuedAndOnlyTheClassNameIsLogged() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(DemandCheck.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        int before = enqueued();
        try {
            save("ann@example.com", "{\"titles\":[\"Secret Title\"],\"country\":\"US\",\"confirmed\":true}");
        } finally {
            logger.detachAppender(appender);
        }
        List<String> lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.toList());

        assertThat(enqueued()).isEqualTo(before);
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0)).contains("UnreadableFitRulesException").doesNotContain("Secret Title");
    }

    @Test
    void theRequestAndItsLogLineHoldNoTitleOrPlace() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(DemandCheck.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            save("ann@example.com", rules(",\"confirmed\":true"));
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).isNotEmpty().allSatisfy(event ->
                assertThat(event.getFormattedMessage()).doesNotContain("Product Designer").doesNotContain("US"));
    }
}
