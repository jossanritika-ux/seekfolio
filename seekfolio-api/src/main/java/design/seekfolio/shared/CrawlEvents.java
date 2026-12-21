package design.seekfolio.shared;

import java.util.function.Consumer;

/**
 * How the crawl tells the rest of the application it has ended, without {@code ingest} knowing who
 * listens. {@code ingest} publishes through this interface and depends on nothing else of the listeners.
 */
public interface CrawlEvents {

    /** Hands the event to every listener; one listener failing never stops the others or the caller. */
    void publish(CrawlCompleted event);

    /** Registers a listener for every later event. */
    void onCompleted(Consumer<CrawlCompleted> listener);
}
