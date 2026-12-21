package design.seekfolio.accounts;

import design.seekfolio.shared.CrawlCompleted;
import design.seekfolio.shared.CrawlEvents;
import org.springframework.stereotype.Component;

/**
 * Starts the alert run when a crawl has ended and stored postings it could trust ({@code succeeded}); a
 * crawl that failed everywhere has nothing new to tell anyone. The crawl hears of this only through
 * {@link CrawlEvents}. A failure here is the event bus's to contain: it never reaches the crawl.
 */
@Component
class AlertListener {

    AlertListener(CrawlEvents events, AlertService alerts) {
        events.onCompleted(event -> handle(event, alerts));
    }

    private static void handle(CrawlCompleted event, AlertService alerts) {
        if (event.succeeded()) {
            alerts.runAfterCrawl(event.finishedAt());
        }
    }
}
