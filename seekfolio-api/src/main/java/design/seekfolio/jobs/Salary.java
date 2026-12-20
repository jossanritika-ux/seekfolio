package design.seekfolio.jobs;

/**
 * A stated yearly compensation range.
 *
 * <p>A {@link Job} carries a {@code null} salary when the posting did not state
 * one — the absence is meaningful and is never represented as a zero range. The
 * emission rule (yearly USD, {@code min >= 30000}, {@code max >= min}) lives with
 * normalization, which is where a source's text is turned into a range or
 * discarded; this record is the shape that survived that decision.
 *
 * @param min      lower bound of the range
 * @param max      upper bound of the range, never below {@code min}
 * @param currency ISO currency code, e.g. {@code USD}
 */
public record Salary(long min, long max, String currency) {
}
