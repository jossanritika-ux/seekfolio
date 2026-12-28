package design.seekfolio.jobs;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A small in-memory map with a size cap (least recently used goes first) and an age limit per entry.
 * Every method holds the lock; entries are few and small, so that is cheaper than anything cleverer.
 */
final class TtlCache<K, V> {

    private record Entry<V>(V value, Instant at) {
    }

    private final Clock clock;
    private final Duration ttl;
    private final LinkedHashMap<K, Entry<V>> map;

    TtlCache(int maxEntries, Duration ttl, Clock clock) {
        this.clock = clock;
        this.ttl = ttl;
        this.map = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, Entry<V>> eldest) {
                return size() > maxEntries;
            }
        };
    }

    /** The value kept for {@code key}, or {@code null} when there is none or it is too old. */
    synchronized V get(K key) {
        Entry<V> e = map.get(key);
        if (e == null) {
            return null;
        }
        if (!e.at().plus(ttl).isAfter(clock.instant())) {
            map.remove(key);
            return null;
        }
        return e.value();
    }

    synchronized void put(K key, V value) {
        map.put(key, new Entry<>(value, clock.instant()));
    }

    synchronized int size() {
        return map.size();
    }
}
