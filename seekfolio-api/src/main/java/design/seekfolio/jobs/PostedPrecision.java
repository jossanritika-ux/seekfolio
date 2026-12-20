package design.seekfolio.jobs;

/**
 * How much of {@link Job#postedAt()} a source actually told us.
 *
 * <p>Spec §5.2: this is not optional. Some boards give a date with no time, and
 * {@code live.js:313} already excludes date-only postings from the 24-hour
 * "Popping up now" window, because there is no hour to show. Dropping the
 * distinction would make that row display postings it cannot time.
 */
public enum PostedPrecision {

    /** Date only — the time component of {@code postedAt} is not meaningful. */
    DATE,

    /** Full timestamp as given by the source. */
    TIMESTAMP
}
