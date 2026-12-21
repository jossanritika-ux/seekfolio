package design.seekfolio.shared;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory token bucket per key (a client address). Each bucket holds up to {@code burst} tokens and
 * refills at {@code requestsPerMinute}; a request spends one. Memory is bounded: past
 * {@link #MAX_KEYS} the buckets that have refilled completely are dropped (nothing is lost by that),
 * and if the map is still full the remaining newcomers share one bucket.
 */
public final class RateLimiter {

    static final int MAX_KEYS = 10_000;
    private static final String OVERFLOW = "*";

    private final Clock clock;
    private final double burst;
    private final double refillPerMilli;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public RateLimiter(RateLimit limit, Clock clock) {
        this.clock = clock;
        this.burst = limit.burst();
        this.refillPerMilli = limit.requestsPerMinute() / 60_000.0;
    }

    /** Spends a token for {@code key}: {@code 0} when allowed, else the whole seconds to wait (at least 1). */
    public long tryAcquire(String key) {
        long now = clock.millis();
        Bucket bucket = buckets.get(key);
        if (bucket == null) {
            if (buckets.size() >= MAX_KEYS) {
                buckets.values().removeIf(b -> b.isFull(now));
            }
            bucket = buckets.size() >= MAX_KEYS
                    ? buckets.computeIfAbsent(OVERFLOW, k -> new Bucket(now))
                    : buckets.computeIfAbsent(key, k -> new Bucket(now));
        }
        return bucket.take(now);
    }

    int size() {
        return buckets.size();
    }

    private final class Bucket {
        private double tokens = burst;
        private long updated;

        Bucket(long now) {
            this.updated = now;
        }

        synchronized long take(long now) {
            refill(now);
            if (tokens >= 1) {
                tokens -= 1;
                return 0;
            }
            return Math.max(1, (long) Math.ceil((1 - tokens) / refillPerMilli / 1000));
        }

        synchronized boolean isFull(long now) {
            refill(now);
            return tokens >= burst;
        }

        private void refill(long now) {
            if (now > updated) {
                tokens = Math.min(burst, tokens + (now - updated) * refillPerMilli);
                updated = now;
            }
        }
    }
}
