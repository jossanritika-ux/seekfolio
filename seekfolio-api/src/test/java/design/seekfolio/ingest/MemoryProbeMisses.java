package design.seekfolio.ingest;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/** An in-memory {@link ProbeMisses} for tests that need no database. */
class MemoryProbeMisses implements ProbeMisses {

    final Map<String, Instant> misses = new HashMap<>();

    @Override
    public boolean missedSince(String company, Instant since) {
        Instant at = misses.get(company);
        return at != null && !at.isBefore(since);
    }

    @Override
    public void recordMiss(String company, Instant at) {
        misses.put(company, at);
    }
}
