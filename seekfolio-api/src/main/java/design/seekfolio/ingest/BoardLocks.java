package design.seekfolio.ingest;

import java.util.Optional;

/**
 * One lock per board, so an emergency fetch and the normal crawl never work the same board at once.
 * A lock is held for as long as the returned {@link Held} stays open; closing it always releases.
 */
public interface BoardLocks {

    /** The lock for this board if nobody else holds it, empty if someone does. Never waits. */
    Optional<Held> tryLock(String boardId);

    /** A lock that is held until closed. Closing twice is harmless and never throws. */
    interface Held extends AutoCloseable {
        @Override
        void close();
    }
}
