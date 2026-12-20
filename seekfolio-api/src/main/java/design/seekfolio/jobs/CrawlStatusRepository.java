package design.seekfolio.jobs;

import java.util.Optional;

/** Holds the one {@link CrawlStatus}: the latest crawl replaces the previous one. */
public interface CrawlStatusRepository {

    void save(CrawlStatus status);

    /** Empty until the first crawl has finished. */
    Optional<CrawlStatus> find();
}
