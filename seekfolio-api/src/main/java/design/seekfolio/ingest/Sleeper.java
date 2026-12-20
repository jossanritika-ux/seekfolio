package design.seekfolio.ingest;

/** Waits. A seam so that tests of rate limits and back-off do not wait. */
@FunctionalInterface
interface Sleeper {

    void sleep(long millis) throws InterruptedException;

    Sleeper THREAD = Thread::sleep;
}
