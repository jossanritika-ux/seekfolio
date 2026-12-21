package design.seekfolio.ingest;

import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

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
 * @param families            which job titles are kept; a posting is kept when it fits any enabled family
 * @param retention           when a closed posting is deleted
 * @param tiers               how often a board is crawled, by tier, and when a failing board is given up on
 * @param legacyFreshExtras   the pre-families rule: also keep postings of any title that are under 24 hours
 *                            old (up to 15 per Greenhouse board). Off; it exists so the parity tests that
 *                            were captured from live.js can still run it
 */
@ConfigurationProperties("seekfolio.ingest")
public record IngestProperties(List<Board> boards, Integer maxPostingsPerBoard, Integer workdayRefreshDays,
        Http http, Schedule schedule, Closure closure, Families families, Boolean legacyFreshExtras, Retention retention,
        Tiers tiers) {

    @ConstructorBinding
    public IngestProperties {
        boards = boards == null ? List.of() : List.copyOf(boards);
        maxPostingsPerBoard = positive(maxPostingsPerBoard, 2000);
        workdayRefreshDays = positive(workdayRefreshDays, 7);
        http = http == null ? new Http(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null) : http;
        schedule = schedule == null ? new Schedule(null, null, null, null) : schedule;
        closure = closure == null ? new Closure(null, null) : closure;
        families = families == null ? Families.designOnly() : families;
        legacyFreshExtras = legacyFreshExtras != null && legacyFreshExtras;
        retention = retention == null ? new Retention(null) : retention;
        tiers = tiers == null ? new Tiers(null, null, null, null, null) : tiers;
    }

    /** No tier settings: the defaults. */
    public IngestProperties(List<Board> boards, Integer maxPostingsPerBoard, Integer workdayRefreshDays, Http http,
            Schedule schedule, Closure closure, Families families, Boolean legacyFreshExtras, Retention retention) {
        this(boards, maxPostingsPerBoard, workdayRefreshDays, http, schedule, closure, families, legacyFreshExtras,
                retention, null);
    }

    /** No retention setting: the default. */
    public IngestProperties(List<Board> boards, Integer maxPostingsPerBoard, Integer workdayRefreshDays, Http http,
            Schedule schedule, Closure closure, Families families, Boolean legacyFreshExtras) {
        this(boards, maxPostingsPerBoard, workdayRefreshDays, http, schedule, closure, families, legacyFreshExtras,
                null);
    }

    /** The default families and no fresh extras. */
    public IngestProperties(List<Board> boards, Integer maxPostingsPerBoard, Integer workdayRefreshDays, Http http,
            Schedule schedule, Closure closure) {
        this(boards, maxPostingsPerBoard, workdayRefreshDays, http, schedule, closure, null, null);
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
     * The job families ({@code seekfolio.ingest.families.*}). Absent altogether, only the design
     * family is on, with the rule live.js has always used; the shipped application.yml turns all
     * four on. A family missing from the configuration is off.
     */
    public record Families(Family design, Family tech, Family sales, Family marketing) {

        public Families {
            design = validated("design", design);
            tech = validated("tech", tech);
            sales = validated("sales", sales);
            marketing = validated("marketing", marketing);
        }

        /** Only design, as live.js's {@code isDesign} reads it. */
        static Families designOnly() {
            return new Families(new Family(true, List.of("design"), List.of(
                    "engineer|instructional|learning design|recruiter|program manager|chip|silicon|asic|physical|mechanical|electrical")),
                    null, null, null);
        }

        private static Family validated(String name, Family family) {
            Family f = family == null ? new Family(false, null, null) : family;
            f.validate(name);
            return f;
        }
    }

    /**
     * One family of job titles.
     *
     * @param enabled whether a posting can be kept because of this family
     * @param include case-insensitive regular expressions; a title containing a match of any of them fits
     * @param exclude case-insensitive regular expressions; a title containing a match of any of them does not
     *                fit, even when it matches an include
     */
    public record Family(Boolean enabled, List<String> include, List<String> exclude) {

        public Family {
            enabled = enabled != null && enabled;
            include = include == null ? List.of() : List.copyOf(include);
            exclude = exclude == null ? List.of() : List.copyOf(exclude);
        }

        /** Fails with the family and the position of the bad expression; the expression itself is not echoed. */
        private void validate(String name) {
            check(name, "include", include);
            check(name, "exclude", exclude);
        }

        private static void check(String name, String list, List<String> patterns) {
            for (int i = 0; i < patterns.size(); i++) {
                try {
                    Pattern.compile(patterns.get(i), Pattern.CASE_INSENSITIVE);
                } catch (PatternSyntaxException | NullPointerException e) {
                    String why = e instanceof PatternSyntaxException p ? ": " + p.getDescription() : "";
                    throw new IllegalArgumentException("seekfolio.ingest.families." + name + "." + list + "[" + i
                            + "] is not a valid regular expression" + why);
                }
            }
        }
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

    /**
     * When {@code RetentionService} deletes a closed posting.
     *
     * @param closedDays a posting closed more than this many days ago is deleted, with its raw payload,
     *                   at the end of a crawl. Default 60; {@code 0} keeps closed postings for ever;
     *                   a negative number stops the start-up
     */
    public record Retention(Integer closedDays) {

        public Retention {
            closedDays = closedDays == null ? 60 : closedDays;
            if (closedDays < 0) {
                throw new IllegalArgumentException(
                        "seekfolio.ingest.retention.closed-days must be 1 or more, or 0 to keep closed postings");
            }
        }
    }

    /**
     * How often each tier is crawled and when a board is given up on.
     *
     * @param hot                   interval for a board a user wanted in the last 14 days
     * @param warm                  interval for an ordinary board
     * @param cold                  interval for a board with no open jobs
     * @param maxConsecutiveFailures failed crawls in a row after which a board becomes {@code DISABLED}
     * @param runBudget             most boards one crawl run reads
     */
    public record Tiers(Duration hot, Duration warm, Duration cold, Integer maxConsecutiveFailures,
            Integer runBudget) {

        public Tiers {
            hot = orDefault(hot, Duration.ofHours(6));
            warm = orDefault(warm, Duration.ofHours(24));
            cold = orDefault(cold, Duration.ofDays(7));
            maxConsecutiveFailures = positive(maxConsecutiveFailures, 5);
            runBudget = positive(runBudget, 500);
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
