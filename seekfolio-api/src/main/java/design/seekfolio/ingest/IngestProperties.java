package design.seekfolio.ingest;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.util.unit.DataSize;

/**
 * {@code seekfolio.ingest.*} in application.yml. Every limit the crawl observes is here and
 * has a default, so a missing key never means "unlimited".
 *
 * @param boards              the boards to crawl
 * @param maxPostingsPerBoard postings read from one board in one crawl; the rest are counted as skipped
 * @param workdayRefreshDays  a Workday posting is read again once its stored payload is older than this
 * @param http                limits of the polite HTTP client
 * @param schedule            the scheduled crawl
 * @param closure             when a vanished posting is closed
 */
@ConfigurationProperties("seekfolio.ingest")
public record IngestProperties(List<Board> boards, Integer maxPostingsPerBoard, Integer workdayRefreshDays,
        Http http, Schedule schedule, Closure closure) {

    @ConstructorBinding
    public IngestProperties {
        boards = boards == null ? List.of() : List.copyOf(boards);
        maxPostingsPerBoard = positive(maxPostingsPerBoard, 2000);
        workdayRefreshDays = positive(workdayRefreshDays, 7);
        http = http == null ? new Http(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null) : http;
        schedule = schedule == null ? new Schedule(null, null, null, null) : schedule;
        closure = closure == null ? new Closure(null, null) : closure;
    }

    /** Every closure limit takes its default. */
    public IngestProperties(List<Board> boards, Integer maxPostingsPerBoard, Integer workdayRefreshDays, Http http,
            Schedule schedule) {
        this(boards, maxPostingsPerBoard, workdayRefreshDays, http, schedule, null);
    }

    /** Only the boards; every limit takes its default. */
    public IngestProperties(List<Board> boards) {
        this(boards, null, null, null, null, null);
    }

    /**
     * Limits of {@code DefaultPoliteHttpClient}.
     *
     * @param connectTimeout          TCP connect, per attempt
     * @param totalTimeout            connect, handshake, request and the whole response, per attempt
     * @param maxListResponseSize     the longest answer to a board's list request; a longer body is
     *                                abandoned while it is being read. Ashby and Lever lists carry
     *                                every posting's full text (OpenAI measured 14.9 MB)
     * @param maxDetailResponseSize   the longest answer to any other request (a posting's detail,
     *                                robots.txt, Hunter), abandoned the same way
     * @param sizeWarningRatio        a board whose list is larger than this share of
     *                                {@code maxListResponseSize} is flagged {@code nearCap}, in (0, 1]
     * @param requestsPerSecond       sustained rate to one host (token bucket refill)
     * @param burst                   bucket size: requests to one host allowed back to back
     * @param maxRetries              retries after a 429 or 5xx answer
     * @param backoffBase             wait before the first retry; doubles each time, plus jitter
     * @param retryAfterCap           the longest {@code Retry-After} that is honoured
     * @param circuitFailureThreshold consecutive failed attempts to one host that open its circuit
     * @param circuitOpenFor          how long an open circuit refuses, before one trial request
     * @param maxRedirects            redirect hops followed, each one re-checked
     * @param robotsTtl               how long a read robots.txt is trusted
     * @param robotsFailureTtl        how long a host whose robots.txt could not be read is treated as disallowed
     */
    public record Http(Duration connectTimeout, Duration totalTimeout, DataSize maxListResponseSize,
            DataSize maxDetailResponseSize, Double sizeWarningRatio, Double requestsPerSecond, Integer burst, Integer maxRetries, Duration backoffBase,
            Duration retryAfterCap, Integer circuitFailureThreshold, Duration circuitOpenFor,
            Integer maxRedirects, Duration robotsTtl, Duration robotsFailureTtl) {

        public Http {
            connectTimeout = orDefault(connectTimeout, Duration.ofSeconds(5));
            totalTimeout = orDefault(totalTimeout, Duration.ofSeconds(20));
            maxListResponseSize = positiveSize(maxListResponseSize, DataSize.ofMegabytes(32));
            maxDetailResponseSize = positiveSize(maxDetailResponseSize, DataSize.ofMegabytes(2));
            sizeWarningRatio = sizeWarningRatio == null || !(sizeWarningRatio > 0 && sizeWarningRatio <= 1)
                    ? 0.5 : sizeWarningRatio;
            requestsPerSecond = requestsPerSecond == null || requestsPerSecond <= 0 ? 2.0 : requestsPerSecond;
            burst = positive(burst, 2);
            maxRetries = maxRetries == null || maxRetries < 0 ? 3 : maxRetries;
            backoffBase = orDefault(backoffBase, Duration.ofMillis(500));
            retryAfterCap = orDefault(retryAfterCap, Duration.ofSeconds(60));
            circuitFailureThreshold = positive(circuitFailureThreshold, 5);
            circuitOpenFor = orDefault(circuitOpenFor, Duration.ofMinutes(5));
            maxRedirects = maxRedirects == null || maxRedirects < 0 ? 3 : maxRedirects;
            robotsTtl = orDefault(robotsTtl, Duration.ofHours(24));
            robotsFailureTtl = orDefault(robotsFailureTtl, Duration.ofHours(1));
        }
    }

    /**
     * The scheduled crawl. Off unless {@code enabled} is {@code true}: tests and local runs
     * never reach the network by accident.
     *
     * @param enabled      whether {@code CrawlScheduler} exists at all
     * @param interval     pause between the end of one crawl and the start of the next
     * @param initialDelay wait after start-up before the first crawl
     * @param stagger      pause between one board and the next within a crawl
     */
    public record Schedule(Boolean enabled, Duration interval, Duration initialDelay, Duration stagger) {

        public Schedule {
            enabled = enabled != null && enabled;
            interval = orDefault(interval, Duration.ofHours(6));
            initialDelay = orDefault(initialDelay, Duration.ofMinutes(1));
            stagger = stagger == null || stagger.isNegative() ? Duration.ofSeconds(2) : stagger;
        }
    }

    /**
     * When {@code ClosureSweep} closes a posting.
     *
     * @param requiredCrawls     a posting is closed once absent from this many successful crawls of its
     *                           board in a row; nothing is closed before the board has that many on record
     * @param emptyAnswerMinOpen a board that lists nothing while the store holds at least this many open
     *                           postings for it is not swept: an empty answer is suspicious, not proof
     */
    public record Closure(Integer requiredCrawls, Integer emptyAnswerMinOpen) {

        public Closure {
            requiredCrawls = positive(requiredCrawls, 3);
            emptyAnswerMinOpen = positive(emptyAnswerMinOpen, 1);
        }
    }

    private static int positive(Integer value, int fallback) {
        return value == null || value <= 0 ? fallback : value;
    }

    private static DataSize positiveSize(DataSize value, DataSize fallback) {
        return value == null || value.toBytes() <= 0 ? fallback : value;
    }

    private static Duration orDefault(Duration value, Duration fallback) {
        return value == null || value.isNegative() || value.isZero() ? fallback : value;
    }
}
