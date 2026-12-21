package design.seekfolio.shared;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CrawlEventsTest {

    private static final CrawlCompleted EVENT = new CrawlCompleted(Instant.parse("2026-12-20T10:00:00Z"), true);

    @Test
    void everyListenerGetsTheEventInOrder() {
        CrawlEvents events = new InMemoryCrawlEvents();
        List<String> seen = new ArrayList<>();
        events.onCompleted(e -> seen.add("first " + e.succeeded()));
        events.onCompleted(e -> seen.add("second " + e.finishedAt()));

        events.publish(EVENT);

        assertThat(seen).containsExactly("first true", "second 2026-12-20T10:00:00Z");
    }

    @Test
    void aFailingListenerStopsNeitherTheOthersNorThePublisher() {
        CrawlEvents events = new InMemoryCrawlEvents();
        List<String> seen = new ArrayList<>();
        events.onCompleted(e -> {
            throw new IllegalStateException("alice@example.com");
        });
        events.onCompleted(e -> seen.add("ran"));

        events.publish(EVENT);

        assertThat(seen).containsExactly("ran");
    }

    @Test
    void publishingWithNoListenerIsHarmless() {
        new InMemoryCrawlEvents().publish(EVENT);
    }
}
