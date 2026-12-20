package design.seekfolio.jobs;

/**
 * How many boards are configured. The boards live in the ingest configuration; the read API reports
 * only this number (as {@code boardCount}), so the jobs package knows nothing of ingest.
 */
@FunctionalInterface
public interface BoardCount {

    /** Nothing is known: zero boards. */
    BoardCount NONE = () -> 0;

    /** The number of configured boards. */
    int get();
}
