package design.seekfolio.jobs;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Keeps two crawls from running at once, whichever process started them: the in-app scheduler, a
 * one-shot crawl-mode run, or both on the same database.
 */
public interface CrawlLock {

    /**
     * Runs {@code work} while holding the crawl lock and releases the lock afterwards, whether or
     * not the work threw.
     *
     * @return the work's result, or empty without running it when another crawl holds the lock
     * @throws JobPersistenceException when the lock could not be asked for at all (for example the
     *         database is unreachable)
     */
    <T> Optional<T> runExclusively(Supplier<T> work);
}
