package design.seekfolio.accounts;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import design.seekfolio.accounts.AlertRepository.Recipient;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The alert run, started by a crawl that has ended ({@link AlertListener}). For each user who is not being
 * deleted, has alerts on and is due (every crawl for {@code AFTER_CRAWL}, 24 hours after the last alert for
 * {@code DAILY}, 7 days for {@code WEEKLY}), it collects the open jobs first seen since their last alert
 * (the last 24 hours for a user who has had none) that match any of their saved searches and have not been
 * mailed to them, and sends <em>one</em> email with at most {@code maxJobsPerEmail} of them, newest first,
 * and a count of the rest. Only then are the listed jobs recorded and the last alert moved, so a failed send
 * is tried again at the next crawl, and a job is never mailed twice. A failure for one user (the mailer is
 * down, the database refuses a write) is logged by exception class and never stops the others.
 *
 * <p>Jobs beyond the cap are not mailed later: the last alert moves past them, so a long outage ends in one
 * email with "and N more", not a flood. Not web-only: the crawl process has no web server.
 */
@Service
class AlertService {

    private static final Logger LOG = LoggerFactory.getLogger(AlertService.class);

    private static final Duration FIRST_WINDOW = Duration.ofHours(24);
    private static final Duration DAILY = Duration.ofHours(24);
    private static final Duration WEEKLY = Duration.ofDays(7);

    private final AlertRepository alerts;
    private final SearchRepository searches;
    private final JobRepository jobs;
    private final Mailer mailer;
    private final AlertMatcher matcher;
    private final AlertComposer composer;
    private final AccountsProperties properties;
    private final Clock clock;

    AlertService(AlertRepository alerts, SearchRepository searches, JobRepository jobs, Mailer mailer,
            AlertMatcher matcher, AlertComposer composer, AccountsProperties properties, Clock clock) {
        this.alerts = alerts;
        this.searches = searches;
        this.jobs = jobs;
        this.mailer = mailer;
        this.matcher = matcher;
        this.composer = composer;
        this.properties = properties;
        this.clock = clock;
    }

    /** Mails every user who is due; returns how many emails went out. */
    int runAfterCrawl(Instant finishedAt) {
        List<Recipient> due = alerts.recipients().stream().filter(user -> isDue(user, finishedAt)).toList();
        if (due.isEmpty()) {
            return 0;
        }
        Instant earliest = due.stream().map(user -> since(user, finishedAt)).min(Instant::compareTo).orElseThrow();
        List<Job> candidates = jobs.openJobsFirstSeenAfter(earliest);
        int sent = 0;
        int failed = 0;
        for (Recipient user : due) {
            try {
                if (alertOne(user, candidates, finishedAt)) {
                    sent++;
                }
            } catch (RuntimeException e) {
                failed++;
                // The class only: the message of a mail or database failure can carry an address.
                LOG.warn("alert not sent: {}", e.getClass().getSimpleName());
            }
        }
        LOG.info("alert run finished: due={} sent={} failed={}", due.size(), sent, failed);
        return sent;
    }

    private boolean alertOne(Recipient user, List<Job> candidates, Instant finishedAt) {
        Instant since = since(user, finishedAt);
        List<SavedSearch> mine = searches.searchesOf(user.id());
        List<Job> matching = candidates.stream()
                .filter(job -> job.firstSeenAt().isAfter(since))
                .filter(job -> matcher.matchesAny(mine, job))
                .toList();
        if (matching.isEmpty()) {
            return false;
        }
        Set<String> already = alerts.alreadyAlerted(user.id(), matching.stream().map(Job::id).toList());
        List<Job> fresh = matching.stream().filter(job -> !already.contains(job.id())).toList();
        if (fresh.isEmpty()) {
            return false;
        }
        int cap = properties.alerts().maxJobsPerEmail();
        List<Job> listed = fresh.size() > cap ? fresh.subList(0, cap) : fresh;
        mailer.send(composer.compose(user.email(), user.id(), listed, fresh.size() - listed.size()));
        alerts.recordSent(user.id(), listed.stream().map(Job::id).toList(), clock.instant(), finishedAt);
        return true;
    }

    private static boolean isDue(Recipient user, Instant now) {
        // Belt and braces: the query already leaves these out; never mail a user who is off or never opted in.
        if ("OFF".equals(user.frequency()) || user.consentAt() == null) {
            return false;
        }
        if (user.lastAlertAt() == null || "AFTER_CRAWL".equals(user.frequency())) {
            return true;
        }
        Duration every = "WEEKLY".equals(user.frequency()) ? WEEKLY : DAILY;
        return !now.isBefore(user.lastAlertAt().plus(every));
    }

    private static Instant since(Recipient user, Instant finishedAt) {
        return user.lastAlertAt() != null ? user.lastAlertAt() : finishedAt.minus(FIRST_WINDOW);
    }
}
