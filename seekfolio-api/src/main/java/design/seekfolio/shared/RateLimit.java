package design.seekfolio.shared;

/**
 * A token bucket per key.
 *
 * @param burst             requests allowed back to back (the bucket size)
 * @param requestsPerMinute the sustained rate the bucket refills at
 */
public record RateLimit(int burst, int requestsPerMinute) {

    public RateLimit {
        burst = burst > 0 ? burst : 30;
        requestsPerMinute = requestsPerMinute > 0 ? requestsPerMinute : 60;
    }
}
