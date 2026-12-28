package design.seekfolio.jobs;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.shared.ClientAddress;
import design.seekfolio.shared.JacksonConfig;
import design.seekfolio.shared.RateLimiter;
import design.seekfolio.shared.SignedInUser;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/jobs}: every open posting plus how the last crawl went, in the shape of spec §4.1, without
 * the postings' text; {@code GET /api/jobs/{id}} serves one open posting's text.
 *
 * <p>The body is built from the store and kept in memory. Each request does one single-row read of the
 * stored {@link CrawlStatus}; the body is rebuilt only when that crawl's {@code fetchedAt} changed (or
 * the kept copy is older than {@code seekfolio.api.cache-max-age}, so a closure made outside a crawl
 * still shows up). If the store cannot be read, the last good body is served with its own
 * {@code fetchedAt}, which is how stale data stays honest. The ETag is a hash of the body, sent weak so that the server may
 * compress it, and
 * {@code If-None-Match} is honoured with 304.
 *
 * <p>Both endpoints need a signed-in session (the security chain answers 401 before this class runs).
 * Requests are rationed per client address and, when signed in, per user, by token buckets. Only the one configured origin may
 * read the response from another origin, and only by GET.
 */
@RestController
@RequestMapping("/api/jobs")
@CrossOrigin(origins = "${seekfolio.api.cors-origin:http://localhost:8080}", methods = RequestMethod.GET,
        allowedHeaders = "If-None-Match", exposedHeaders = {"ETag", "Retry-After"})
public class JobApiController {

    private static final Logger LOG = LoggerFactory.getLogger(JobApiController.class);
    private static final ObjectMapper JSON = JacksonConfig.hardenedMapper();
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{1,100}$");

    private final JobRepository jobs;
    private final CrawlStatusRepository statuses;
    private final ApiProperties properties;
    private final Clock clock;
    private final LogoDomains logoDomains;
    private final BoardCount boardCount;
    private final RateLimiter limiter;
    private final RateLimiter userLimiter;
    private volatile Snapshot current;
    @Value("${seekfolio.api.warm-on-start:false}")
    private boolean warmOnStart;
    /** Signals by job id, so a rebuild only reads the postings whose text changed. Guarded by {@code this}. */
    private Map<String, Signals> signals = Map.of();

    /** A controller whose postings have no logo domain. */
    public JobApiController(JobRepository jobs, CrawlStatusRepository statuses, ApiProperties properties, Clock clock) {
        this(jobs, statuses, properties, clock, LogoDomains.NONE);
    }

    /** A controller that does not know how many boards are configured. */
    public JobApiController(JobRepository jobs, CrawlStatusRepository statuses, ApiProperties properties, Clock clock,
            LogoDomains logoDomains) {
        this(jobs, statuses, properties, clock, logoDomains, BoardCount.NONE);
    }

    @Autowired
    public JobApiController(JobRepository jobs, CrawlStatusRepository statuses, ApiProperties properties, Clock clock,
            LogoDomains logoDomains, BoardCount boardCount) {
        this.jobs = jobs;
        this.statuses = statuses;
        this.properties = properties;
        this.clock = clock;
        this.logoDomains = logoDomains;
        this.boardCount = boardCount;
        this.limiter = new RateLimiter(properties.rateLimit(), clock);
        this.userLimiter = new RateLimiter(properties.rateLimit(), clock);
    }

    @GetMapping
    public ResponseEntity<byte[]> list(
            HttpServletRequest request,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        ResponseEntity<byte[]> limited = limited(request);
        if (limited != null) {
            return limited;
        }
        Snapshot snapshot = snapshot();
        if (matches(ifNoneMatch, snapshot.etag())) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .eTag(weak(snapshot.etag())).cacheControl(CacheControl.noCache()).build();
        }
        return ResponseEntity.ok()
                .eTag(weak(snapshot.etag())).cacheControl(CacheControl.noCache())
                .contentType(MediaType.APPLICATION_JSON).body(snapshot.body());
    }

    /**
     * One page of the list, filtered and sorted here. A POST so that the visitor's fit rules travel in the
     * body and stay out of addresses and access logs. It changes nothing.
     */
    @PostMapping("/search")
    public ResponseEntity<byte[]> search(HttpServletRequest request, @RequestBody JobSearch.Query query) {
        ResponseEntity<byte[]> limited = limited(request);
        if (limited != null) {
            return limited;
        }
        Snapshot snapshot = snapshot();
        JobSearch.Result result = JobSearch.run(snapshot.items(), query, clock.instant());
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                    .body(JSON.writeValueAsBytes(new SearchResponse(snapshot.header().fetchedAt(),
                            snapshot.header().boardCount(), snapshot.header().failedSources(), result.total(),
                            result.page(), result.jobs())));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("search response could not be serialised", e);
        }
    }

    /** The distinct places of the open postings, for the Country, State and City choices. */
    @GetMapping("/places")
    public ResponseEntity<byte[]> places(HttpServletRequest request) {
        ResponseEntity<byte[]> limited = limited(request);
        if (limited != null) {
            return limited;
        }
        List<Map<String, Object>> places = snapshot().items().stream().flatMap(item -> Stream.concat(
                        item.places() == null ? Stream.<Place>empty() : item.places().stream(),
                        item.countries() == null ? Stream.<Place>empty()
                                : item.countries().stream().map(country -> new Place(country, null, null))))
                .distinct().map(place -> {
                    Map<String, Object> entry = new HashMap<>();
                    entry.put("country", place.country());
                    entry.put("region", place.region());
                    entry.put("city", place.city());
                    return entry;
                }).toList();
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                    .body(JSON.writeValueAsBytes(Map.of("places", places)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("places could not be serialised", e);
        }
    }

    /**
     * One open posting's full text, which the list leaves out. The id is checked against a whitelist before
     * it goes near the store (where it is a bound parameter regardless); an unknown or closed posting is a
     * 404 with the same fixed body.
     */
    @GetMapping("/{id}")
    public ResponseEntity<byte[]> text(
            @PathVariable("id") String id,
            HttpServletRequest request,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        ResponseEntity<byte[]> limited = limited(request);
        if (limited != null) {
            return limited;
        }
        if (!ID.matcher(id).matches()) {
            return error(HttpStatus.BAD_REQUEST, "bad_id");
        }
        Optional<String> text = jobs.findOpenText(id);
        if (text.isEmpty()) {
            return error(HttpStatus.NOT_FOUND, "not_found");
        }
        byte[] body;
        try {
            body = JSON.writeValueAsBytes(new JobTextResponse(id, text.get()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("job text could not be serialised", e);
        }
        String etag = '"' + sha256Hex(body) + '"';
        if (matches(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(weak(etag)).cacheControl(CacheControl.noCache()).build();
        }
        return ResponseEntity.ok().eTag(weak(etag)).cacheControl(CacheControl.noCache())
                .contentType(MediaType.APPLICATION_JSON).body(body);
    }

    /**
     * The 429 for a request over budget, else {@code null}. Two budgets apply: the client address's and,
     * for a signed-in request, the user's (so one account cannot spread its requests over many addresses).
     */
    private ResponseEntity<byte[]> limited(HttpServletRequest request) {
        long wait = limiter.tryAcquire(ClientAddress.of(request, properties.trustForwarded(),
                properties.clientAddressHeader(), properties.clientAddressSecret()));
        String user = SignedInUser.idOf(request);
        if (wait == 0 && user != null) {
            wait = userLimiter.tryAcquire(user);
        }
        if (wait > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, Long.toString(wait)).build();
        }
        return null;
    }

    private static ResponseEntity<byte[]> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(("{\"error\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    private Snapshot snapshot() {
        Snapshot kept = current;
        try {
            Optional<CrawlStatus> status = statuses.find();
            if (kept != null && fresh(kept, status)) {
                return kept;
            }
            synchronized (this) {
                kept = current;
                if (kept != null && fresh(kept, status)) {
                    return kept;
                }
                current = build(status);
                return current;
            }
        } catch (RuntimeException e) {
            if (kept == null) {
                throw e;
            }
            // Never the message: a driver error can carry connection details.
            LOG.warn("job store unreadable, serving the last good response: {}", e.getClass().getSimpleName());
            return kept;
        }
    }

    /** Builds the list as the server starts, so the first visitor does not wait for it. */
    @EventListener(ApplicationReadyEvent.class)
    void warm() {
        if (!warmOnStart) {
            return;
        }
        Thread.ofPlatform().daemon().name("job-list-warm").start(() -> {
            try {
                snapshot();
            } catch (RuntimeException e) {
                LOG.warn("job list not built at start-up: {}", e.getClass().getSimpleName());
            }
        });
    }

    private boolean fresh(Snapshot kept, Optional<CrawlStatus> status) {
        return Objects.equals(kept.fetchedAt(), status.map(CrawlStatus::fetchedAt).orElse(null))
                && kept.builtAt().plus(properties.cacheMaxAge()).isAfter(clock.instant());
    }

    private Snapshot build(Optional<CrawlStatus> status) {
        List<Job> open = jobs.findAllOpen();
        Map<String, String> companies = new HashMap<>();
        open.forEach(job -> companies.putIfAbsent(job.source(), job.company()));
        List<String> failed = status.map(CrawlStatus::failedSources).orElse(List.of()).stream()
                .map(source -> companies.getOrDefault(source, boardName(source))).toList();
        Instant fetchedAt = status.map(CrawlStatus::fetchedAt).orElse(null);
        Map<String, Signals> next = new HashMap<>();
        for (Job job : open) {
            int textHash = Objects.hashCode(job.descriptionText());
            Signals known = signals.get(job.id());
            next.put(job.id(), known != null && known.textHash() == textHash ? known
                    : new Signals(textHash, JobSignals.of(job.descriptionText())));
        }
        signals = next;
        JobResponse response = new JobResponse(
                fetchedAt == null ? null : fetchedAt.truncatedTo(ChronoUnit.MILLIS).toString(),
                boardCount.get(), failed, open.stream().map(job -> JobResponse.Item.from(job, logoDomains.forSource(job.source()),
                        next.get(job.id()).signals())).toList());
        try {
            byte[] body = JSON.writeValueAsBytes(response);
            return new Snapshot(fetchedAt, clock.instant(), body, '"' + sha256Hex(body) + '"', response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("job response could not be serialised", e);
        }
    }

    /**
     * The banner names companies, but the store keeps {@code "<provider>:<token>"}. A board with no open
     * posting has no company to read it from, so its token stands in, capitalised.
     */
    private static String boardName(String source) {
        String token = source.substring(source.indexOf(':') + 1);
        return token.isEmpty() ? source : Character.toUpperCase(token.charAt(0)) + token.substring(1);
    }

    /** {@code If-None-Match} is a list of tags or {@code *}; GET compares them weakly. */
    private static String weak(String etag) {
        return "W/" + etag;
    }

    private static boolean matches(String header, String etag) {
        if (header == null) {
            return false;
        }
        for (String candidate : header.split(",")) {
            String tag = candidate.strip();
            if (tag.equals("*") || (tag.startsWith("W/") ? tag.substring(2) : tag).equals(etag)) {
                return true;
            }
        }
        return false;
    }

    private static String sha256Hex(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private record Signals(int textHash, JobSignals signals) {
    }

    private record SearchResponse(String fetchedAt, Integer boardCount, List<String> failedSources, int total,
            int page, List<JobResponse.Item> jobs) {
    }

    private record Snapshot(Instant fetchedAt, Instant builtAt, byte[] body, String etag, JobResponse header) {
        List<JobResponse.Item> items() {
            return header.jobs();
        }
    }
}
