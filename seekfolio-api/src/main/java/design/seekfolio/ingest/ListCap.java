package design.seekfolio.ingest;

import java.util.OptionalLong;

/**
 * The list-response cap learned for the board being crawled on this thread. The polite client holds a
 * list answer to the smaller of this and its global limit, so a board that has always been small cannot
 * suddenly send tens of megabytes, while the global limit stays the ceiling.
 */
final class ListCap {

    private static final ThreadLocal<Long> CURRENT = new ThreadLocal<>();

    private ListCap() {
    }

    /** Runs {@code work} with {@code capBytes} (when present) as this thread's list cap, then removes it. */
    static <T> T with(OptionalLong capBytes, java.util.function.Supplier<T> work) {
        Long before = CURRENT.get();
        if (capBytes.isPresent()) {
            CURRENT.set(capBytes.getAsLong());
        }
        try {
            return work.get();
        } finally {
            if (before == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(before);
            }
        }
    }

    /** The cap in force on this thread, if any. */
    static OptionalLong current() {
        Long v = CURRENT.get();
        return v == null ? OptionalLong.empty() : OptionalLong.of(v);
    }
}
