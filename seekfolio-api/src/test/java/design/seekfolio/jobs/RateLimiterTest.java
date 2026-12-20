package design.seekfolio.jobs;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

    private static final class Ticking extends Clock {
        long millis = 1_000_000;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis);
        }
    }

    @Test
    void waitIsTheTimeUntilOneTokenIsBack() {
        Ticking clock = new Ticking();
        RateLimiter limiter = new RateLimiter(new ApiProperties.RateLimit(1, 30), clock);

        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isEqualTo(2);
        clock.millis += 1_000;
        assertThat(limiter.tryAcquire("a")).isEqualTo(1);
        clock.millis += 1_000;
        assertThat(limiter.tryAcquire("a")).isZero();
    }

    @Test
    void memoryStaysBoundedAndRefilledBucketsAreDroppedFirst() {
        Ticking clock = new Ticking();
        RateLimiter limiter = new RateLimiter(new ApiProperties.RateLimit(1, 60), clock);
        for (int i = 0; i < RateLimiter.MAX_KEYS; i++) {
            limiter.tryAcquire("ip-" + i);
        }
        assertThat(limiter.size()).isEqualTo(RateLimiter.MAX_KEYS);

        // Every bucket is empty: newcomers cannot get a key of their own and share one bucket.
        assertThat(limiter.tryAcquire("newcomer")).isZero();
        assertThat(limiter.tryAcquire("another")).isPositive();
        assertThat(limiter.size()).isEqualTo(RateLimiter.MAX_KEYS + 1);

        // Once the buckets have refilled they are dropped to make room.
        clock.millis += 5_000;
        limiter.tryAcquire("late");
        assertThat(limiter.size()).isLessThan(5);
    }
}
