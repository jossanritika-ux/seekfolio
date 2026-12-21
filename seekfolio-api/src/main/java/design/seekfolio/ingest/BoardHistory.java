package design.seekfolio.ingest;

/**
 * What the registry learns about a board's list size from each crawl: a running average, and from it
 * the per-board response cap. The cap is twice the average, never below {@link #FLOOR_BYTES} and never
 * above the 32 MB hard ceiling; the polite client further holds it to the global limit.
 */
public final class BoardHistory {

    /** The least a board's list cap may be, so a board that was small once can still grow. */
    public static final long FLOOR_BYTES = 1L << 20;

    /** The most a board's list cap may be, whatever it has weighed. */
    public static final long CEILING_BYTES = 32L << 20;

    private BoardHistory() {
    }

    /** The average after another list of {@code listBytes}; unchanged when the size is unknown (0 or less). */
    public static long nextAverage(Long previous, long listBytes) {
        if (listBytes <= 0) {
            return previous == null ? 0 : previous;
        }
        return previous == null || previous <= 0 ? listBytes : (previous + listBytes) / 2;
    }

    /** {@code clamp(2 x average, floor, ceiling)}. */
    public static long sizeCap(long averageListBytes) {
        return Math.min(CEILING_BYTES, Math.max(FLOOR_BYTES, 2 * averageListBytes));
    }
}
