package design.seekfolio.shared;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** The in-process {@link CrawlEvents}: listeners run on the publishing thread, in registration order. */
@Component
public class InMemoryCrawlEvents implements CrawlEvents {

    private static final Logger LOG = LoggerFactory.getLogger(InMemoryCrawlEvents.class);

    private final List<Consumer<CrawlCompleted>> listeners = new CopyOnWriteArrayList<>();

    @Override
    public void publish(CrawlCompleted event) {
        for (Consumer<CrawlCompleted> listener : listeners) {
            try {
                listener.accept(event);
            } catch (RuntimeException e) {
                // The exception text is not logged: a listener may carry user data in it.
                LOG.warn("a crawl-completed listener failed ({})", e.getClass().getSimpleName());
            }
        }
    }

    @Override
    public void onCompleted(Consumer<CrawlCompleted> listener) {
        listeners.add(listener);
    }
}
