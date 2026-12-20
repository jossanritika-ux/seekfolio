package design.seekfolio.ingest;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import design.seekfolio.jobs.CrawlSuccessRepository;

/** {@link CrawlSuccessRepository} in memory, with the contract of the SQL one: newest first, latest {@code keep} only. */
final class MemoryCrawlSuccesses implements CrawlSuccessRepository {

    final Map<String, TreeSet<Instant>> bySource = new HashMap<>();

    @Override
    public void record(String source, Instant crawledAt, int keep) {
        TreeSet<Instant> times = bySource.computeIfAbsent(source, s -> new TreeSet<>());
        times.add(crawledAt);
        while (times.size() > keep) {
            times.pollFirst();
        }
    }

    @Override
    public List<Instant> latest(String source, int limit) {
        return bySource.getOrDefault(source, new TreeSet<>()).descendingSet().stream().limit(limit).toList();
    }
}
