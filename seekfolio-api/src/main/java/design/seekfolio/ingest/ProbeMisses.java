package design.seekfolio.ingest;

import java.time.Instant;

/**
 * The companies a probe found on none of the four providers, so a company is not tried again for 30 days.
 * The key is the company name, trimmed and lower-cased by the caller.
 */
public interface ProbeMisses {

    /** Whether this company was recorded as a miss at or after {@code since}. */
    boolean missedSince(String company, Instant since);

    /** Records a miss now, replacing an older one for the same company. */
    void recordMiss(String company, Instant at);
}
