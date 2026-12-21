package design.seekfolio.accounts;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import design.seekfolio.accounts.Mailer.MailMessage;
import design.seekfolio.shared.CrawlCompleted;
import design.seekfolio.shared.CrawlEvents;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The alert run over a real PostgreSQL with a mailer that keeps what it is asked to send: who is mailed,
 * what, how often, and that nothing is ever mailed twice.
 */
class AlertServiceIT extends AlertIntegrationTest {

    private static final String DESIGNERS = "{\"titles\":[\"designer\"]}";

    @Autowired
    private CrawlEvents events;

    private static List<String> logged(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(AlertService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.toList());
    }

    @Test
    void aMatchingJobIsMailedOnceAndNeverAgain() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", null);
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());

        assertThat(alerts.runAfterCrawl(NOW)).isEqualTo(1);

        assertThat(mailer.sent()).hasSize(1);
        MailMessage mail = mailer.sent().get(0);
        assertThat(mail.to()).isEqualTo("ann@example.com");
        assertThat(mail.subject()).isEqualTo("SeekFolio: 1 new job matches your searches");
        assertThat(mail.textBody()).contains("Product Designer - Acme").contains("https://example.com/jobs/1");
        assertThat(loggedJobsOf(ann)).containsExactly("gh-acme-1");
        assertThat(lastAlertOf(ann)).isEqualTo(NOW);

        // Nothing new: the second run mails nothing. (And the same job, seen again, is not new.)
        mailer.clear();
        assertThat(alerts.runAfterCrawl(NOW.plusSeconds(60))).isZero();
        assertThat(mailer.sent()).isEmpty();
    }

    @Test
    void aJobThatAlreadyWentToTheUserIsNotMailedEvenIfTheirLastAlertIsOlder() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", NOW.minus(Duration.ofDays(2)));
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());
        jdbc.getJdbcTemplate().update("INSERT INTO alert_log (user_id, job_id, sent_at) VALUES (?, 'gh-acme-1', ?)",
                ann.value(), Timestamp.from(NOW.minus(Duration.ofDays(1))));

        assertThat(alerts.runAfterCrawl(NOW)).isZero();
        assertThat(mailer.sent()).isEmpty();
    }

    @Test
    void oneMailListsEveryMatchingJobNewestFirstAndOnlyTheMatchingOnes() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", null);
        search(ann, "designers", DESIGNERS);
        search(ann, "remote engineers", "{\"titles\":[\"engineer\"],\"workMode\":\"remote\"}");
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").firstSeenAt(NOW.minusSeconds(3 * 3600)).build(),
                AlertJobs.job().id("gh-acme-2").title("Staff Engineer").workplace("remote").firstSeenAt(NOW.minusSeconds(2 * 3600)).build(),
                AlertJobs.job().id("gh-acme-3").title("Staff Engineer").workplace("on-site").firstSeenAt(NOW.minusSeconds(3600)).build(),
                AlertJobs.job().id("gh-acme-4").title("Brand Designer").firstSeenAt(NOW.minusSeconds(60)).build(),
                AlertJobs.job().id("gh-acme-5").title("Accountant").build());

        alerts.runAfterCrawl(NOW);

        assertThat(mailer.sent()).hasSize(1);
        String body = mailer.sent().get(0).textBody();
        assertThat(mailer.sent().get(0).subject()).isEqualTo("SeekFolio: 3 new jobs match your searches");
        assertThat(body.indexOf("Brand Designer")).isPositive().isLessThan(body.indexOf("Staff Engineer"));
        assertThat(body.indexOf("Staff Engineer")).isLessThan(body.indexOf("Product Designer"));
        assertThat(body).doesNotContain("Accountant");
        assertThat(loggedJobsOf(ann)).containsExactly("gh-acme-1", "gh-acme-2", "gh-acme-4");
    }

    @Test
    void theMailCarriesTheOneClickUnsubscribeInItsHeadersAndItsBody() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", null);
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());

        alerts.runAfterCrawl(NOW);

        MailMessage mail = mailer.sent().get(0);
        String link = mail.headers().get("List-Unsubscribe");
        assertThat(link).startsWith("<http://localhost:8080/api/alerts/unsubscribe?token=").endsWith(">");
        assertThat(mail.headers()).containsEntry("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
        assertThat(mail.textBody()).contains(link.substring(1, link.length() - 1));
    }

    @Test
    void aDailyUserIsSkippedInsideTwentyFourHoursAndMailedAfter() {
        UserId ann = user("ann@example.com", "DAILY", NOW.minus(Duration.ofHours(23)));
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());

        assertThat(alerts.runAfterCrawl(NOW)).isZero();
        assertThat(mailer.sent()).isEmpty();
        assertThat(lastAlertOf(ann)).isEqualTo(NOW.minus(Duration.ofHours(23)));

        // The job waits for the next due run, and is then mailed.
        assertThat(alerts.runAfterCrawl(NOW.plus(Duration.ofHours(1)))).isEqualTo(1);
        assertThat(mailer.sent()).hasSize(1);
        assertThat(lastAlertOf(ann)).isEqualTo(NOW.plus(Duration.ofHours(1)));
    }

    @Test
    void aWeeklyUserIsSkippedInsideSevenDaysAndMailedAfter() {
        UserId ann = user("ann@example.com", "WEEKLY", NOW.minus(Duration.ofDays(6)));
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());

        assertThat(alerts.runAfterCrawl(NOW)).isZero();
        assertThat(alerts.runAfterCrawl(NOW.plus(Duration.ofDays(1)))).isEqualTo(1);
    }

    @Test
    void anAfterCrawlUserIsMailedAtEveryCrawlThatBringsSomethingNew() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", NOW.minus(Duration.ofMinutes(10)));
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").firstSeenAt(NOW.minusSeconds(60)).build());
        alerts.runAfterCrawl(NOW);
        store(AlertJobs.job().id("gh-acme-2").title("UX Designer").firstSeenAt(NOW.plusSeconds(1800)).build());

        alerts.runAfterCrawl(NOW.plusSeconds(3600));

        assertThat(mailer.sent()).hasSize(2);
        assertThat(mailer.sent().get(1).textBody()).contains("UX Designer").doesNotContain("Product Designer");
    }

    @Test
    void aJobFirstSeenBeforeTheLastAlertIsNotNew() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", NOW.minus(Duration.ofHours(2)));
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").firstSeenAt(NOW.minus(Duration.ofHours(3))).build());

        assertThat(alerts.runAfterCrawl(NOW)).isZero();
    }

    @Test
    void aNewUserIsOnlyToldOfTheLastTwentyFourHours() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", null);
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Old Designer").firstSeenAt(NOW.minus(Duration.ofHours(25))).build(),
                AlertJobs.job().id("gh-acme-2").title("Fresh Designer").firstSeenAt(NOW.minus(Duration.ofHours(23))).build());

        alerts.runAfterCrawl(NOW);

        assertThat(mailer.sent()).hasSize(1);
        assertThat(mailer.sent().get(0).textBody()).contains("Fresh Designer").doesNotContain("Old Designer");
    }

    @Test
    void aUserWithNoSearchesGetsNothing() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", null);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());

        assertThat(alerts.runAfterCrawl(NOW)).isZero();

        assertThat(mailer.sent()).isEmpty();
        assertThat(lastAlertOf(ann)).isNull();
    }

    @Test
    void aUserWithAFrequencyButNoRecordedConsentGetsNothing() {
        UserId ann = user("ann@example.com", "DAILY", null, null);
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());

        assertThat(alerts.runAfterCrawl(NOW)).isZero();

        assertThat(mailer.sent()).isEmpty();
        assertThat(loggedJobsOf(ann)).isEmpty();
    }

    @Test
    void aUserWhoSwitchedAlertsOffOrWhoIsBeingDeletedGetsNothing() {
        UserId off = user("off@example.com", "OFF", null);
        UserId gone = user("gone@example.com", "AFTER_CRAWL", null);
        search(off, "designers", DESIGNERS);
        search(gone, "designers", DESIGNERS);
        jdbc.getJdbcTemplate().update("UPDATE users SET deleted_at = ? WHERE id = ?", Timestamp.from(NOW), gone.value());
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());

        assertThat(alerts.runAfterCrawl(NOW)).isZero();

        assertThat(mailer.sent()).isEmpty();
        assertThat(loggedJobsOf(off)).isEmpty();
        assertThat(loggedJobsOf(gone)).isEmpty();
    }

    @Test
    void aClosedJobIsNotMailed() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", null);
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());
        jdbc.getJdbcTemplate().update("UPDATE job SET closed_at = ?", Timestamp.from(NOW));

        assertThat(alerts.runAfterCrawl(NOW)).isZero();
    }

    @Test
    void aCrawlOutageFollowedByABigBatchIsCappedAtTwentyFiveWithAnAndMoreLine() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", NOW.minus(Duration.ofDays(5)));
        search(ann, "designers", DESIGNERS);
        Instant start = NOW.minus(Duration.ofDays(4));
        store(IntStream.rangeClosed(1, 40)
                .mapToObj(n -> AlertJobs.job().id("gh-acme-" + n).title("Designer " + n).firstSeenAt(start.plusSeconds(n * 60L)).build())
                .toArray(design.seekfolio.jobs.Job[]::new));

        alerts.runAfterCrawl(NOW);

        assertThat(mailer.sent()).hasSize(1);
        MailMessage mail = mailer.sent().get(0);
        assertThat(mail.subject()).isEqualTo("SeekFolio: 40 new jobs match your searches");
        assertThat(mail.textBody()).contains("and 15 more").contains("Designer 40").contains("Designer 16").doesNotContain("Designer 15 - ");
        assertThat(loggedJobsOf(ann)).hasSize(25);
        // The 15 left off are not mailed later: the last alert has moved past them.
        mailer.clear();
        assertThat(alerts.runAfterCrawl(NOW.plusSeconds(3600))).isZero();
        assertThat(mailer.sent()).isEmpty();
    }

    @Test
    void twoSearchesThatBothMatchAJobGiveOneLineForItAndEachUserOneMail() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", null);
        UserId bob = user("bob@example.com", "AFTER_CRAWL", null);
        search(ann, "designers", DESIGNERS);
        search(ann, "also designers", "{\"families\":[\"design\"]}");
        search(bob, "designers", DESIGNERS);
        store(IntStream.rangeClosed(1, 3)
                .mapToObj(n -> AlertJobs.job().id("gh-acme-" + n).title("Designer " + n).build())
                .toArray(design.seekfolio.jobs.Job[]::new));

        alerts.runAfterCrawl(NOW);

        assertThat(mailer.sent()).extracting(MailMessage::to).containsExactlyInAnyOrder("ann@example.com", "bob@example.com");
        MailMessage toAnn = mailer.sent().stream().filter(m -> m.to().equals("ann@example.com")).findFirst().orElseThrow();
        assertThat(toAnn.textBody().lines().filter(line -> line.matches("\\d+\\. Designer \\d - Acme")).count()).isEqualTo(3);
        assertThat(loggedJobsOf(ann)).containsExactly("gh-acme-1", "gh-acme-2", "gh-acme-3");
    }

    @Test
    void oneFailingSendDoesNotStopTheOthersAndIsLoggedByExceptionClassOnly() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", null);
        UserId bob = user("bob@example.com", "AFTER_CRAWL", null);
        search(ann, "designers", DESIGNERS);
        search(bob, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());
        mailer.failingFor("ann@example.com");

        List<String> lines = logged(() -> assertThat(alerts.runAfterCrawl(NOW)).isEqualTo(1));

        assertThat(mailer.sent()).extracting(MailMessage::to).containsExactly("bob@example.com");
        assertThat(lines).contains("alert not sent: IllegalStateException");
        assertThat(String.join("\n", lines)).doesNotContain("ann@example.com").doesNotContain("bob@example.com")
                .doesNotContain("smtp down").doesNotContain("unsubscribe");
        // Ann's failed alert is not recorded, so the next run tries again and succeeds.
        assertThat(loggedJobsOf(ann)).isEmpty();
        assertThat(lastAlertOf(ann)).isNull();
        mailer.failingFor(null);
        assertThat(alerts.runAfterCrawl(NOW.plusSeconds(60))).isEqualTo(1);
        assertThat(mailer.sent()).extracting(MailMessage::to).containsExactly("bob@example.com", "ann@example.com");
    }

    @Test
    void anAlertRunNeverLogsAnAddressATokenOrAJob() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", null);
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Secret Designer").build());

        List<String> lines = logged(() -> alerts.runAfterCrawl(NOW));

        assertThat(String.join("\n", lines)).doesNotContain("ann@").doesNotContain("token=").doesNotContain("Secret Designer");
    }

    @Test
    void aCompletedCrawlThatSucceededStartsTheRunThroughTheEventBus() {
        UserId ann = user("ann@example.com", "AFTER_CRAWL", null);
        search(ann, "designers", DESIGNERS);
        store(AlertJobs.job().id("gh-acme-1").title("Product Designer").build());

        events.publish(new CrawlCompleted(NOW, false));
        assertThat(mailer.sent()).isEmpty();

        events.publish(new CrawlCompleted(NOW, true));
        assertThat(mailer.sent()).hasSize(1);
    }
}
