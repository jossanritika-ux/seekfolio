package design.seekfolio.accounts;

import design.seekfolio.shared.CrawlEvents;
import org.springframework.stereotype.Component;

/**
 * Runs the account purge when a crawl has ended, whether or not it stored anything. It depends on
 * {@link AlertListener} so it registers after it: alerts never wait on the purge. A failure here is the
 * event bus's to contain: it never reaches the crawl.
 */
@Component
class PurgeListener {

    PurgeListener(CrawlEvents events, AccountPurgeService purge, AlertListener afterAlerts) {
        events.onCompleted(event -> purge.purgeDueBefore(event.finishedAt()));
    }
}
