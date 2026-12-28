package design.seekfolio.jobs;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.jobs.JobResponse.Item;
import design.seekfolio.shared.ClientAddress;
import design.seekfolio.shared.JacksonConfig;
import design.seekfolio.shared.RateLimiter;
import design.seekfolio.shared.SignedInUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/jobs/today}: only what the Today page shows, so a visit there does not download every open posting.
 * The body is the one {@code POST /api/jobs/search} takes (titles, place, hidden ids, fit rules with the
 * deal-breakers; paging and sorting fields are ignored). The answer is
 * {@code {"fetchedAt", "top": [up to 5 postings, most rules fit first], "popping": {"step", "items": [up to 24]}}},
 * each posting in the list's own shape ({@link Item}, no text), so a posting opened or saved from Today needs nothing
 * more.
 *
 * <p>{@code popping} is the "Popping up now" row: the first of these steps that has postings, newest first, deal-breakers
 * and hidden postings always left out, a date-only posting never in the 24-hour window ({@link JobSearch}). The site
 * words the heading and the note from {@code step} ({@code today-ladder.js}, which runs the same steps itself against
 * an API without this endpoint; change both together):
 * <ol>
 *   <li>{@code 24h}: the last 24 hours, your titles and place</li>
 *   <li>{@code 7d}: the last 7 days, your titles and place</li>
 *   <li>{@code 7d-country}: your country only, when a state or city is chosen</li>
 *   <li>{@code 7d-anywhere}: anywhere, when a country is chosen</li>
 *   <li>{@code 7d-all-titles}: any title, your place</li>
 *   <li>{@code 7d-all-titles-anywhere}: any title, anywhere</li>
 * </ol>
 * None has postings: {@code 7d} with no items.
 *
 * <p>The postings come from the list {@link JobApiController} already keeps in memory: it is asked with the ETag of the
 * copy held here, so nothing is read from the store and the copy is parsed again only when the list changed. That call
 * also spends one request of the list's budget, as {@code GET /api/jobs} did; this endpoint has its own budget as well.
 * Same access rules as the list: a signed-in session (the security chain answers 401 before this class runs).
 */
@RestController
@RequestMapping("/api/jobs")
@CrossOrigin(origins = "${seekfolio.api.cors-origin:http://localhost:8080}", methods = RequestMethod.GET,
        allowedHeaders = "If-None-Match", exposedHeaders = {"ETag", "Retry-After"})
public class JobTodayController {

    static final int TOP = 5;
    static final int POPPING = 24;
    private static final int DAY = 24;
    private static final int WEEK = 168;
    private static final ObjectMapper JSON = JacksonConfig.hardenedMapper();

    /** One step of the "Popping up now" ladder: its window and what it keeps of the visitor's titles and place. */
    record Step(String key, int hours, boolean titles, Where where) {
    }

    enum Where { FULL, COUNTRY, ANY }

    /** The ladder, in order. {@code today-ladder.js} has the same table. */
    static final List<Step> LADDER = List.of(
            new Step("24h", DAY, true, Where.FULL),
            new Step("7d", WEEK, true, Where.FULL),
            new Step("7d-country", WEEK, true, Where.COUNTRY),
            new Step("7d-anywhere", WEEK, true, Where.ANY),
            new Step("7d-all-titles", WEEK, false, Where.FULL),
            new Step("7d-all-titles-anywhere", WEEK, false, Where.ANY));

    record Popping(String step, List<Item> items) {
    }

    private record TodayResponse(String fetchedAt, List<Item> top, Popping popping) {
    }

    /** The list as last parsed, with the ETag it was served under. */
    private record Kept(String etag, JobResponse list) {
    }

    private final JobApiController list;
    private final ApiProperties properties;
    private final Clock clock;
    private final RateLimiter limiter;
    private final RateLimiter userLimiter;
    private volatile Kept kept;

    public JobTodayController(JobApiController list, ApiProperties properties, Clock clock) {
        this.list = list;
        this.properties = properties;
        this.clock = clock;
        this.limiter = new RateLimiter(properties.rateLimit(), clock);
        this.userLimiter = new RateLimiter(properties.rateLimit(), clock);
    }

    @PostMapping("/today")
    public ResponseEntity<byte[]> today(HttpServletRequest request, @RequestBody JobSearch.Query query) {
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
        Kept before = kept;
        ResponseEntity<byte[]> answer = list.list(request, before == null ? null : before.etag());
        Kept now;
        if (answer.getStatusCode() == HttpStatus.NOT_MODIFIED && before != null) {
            now = before;
        } else if (answer.getStatusCode() == HttpStatus.OK) {
            now = parse(answer);
            kept = now;
        } else {
            return answer; // the list's own 429
        }
        List<Item> items = now.list().jobs();
        Instant at = clock.instant();
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                    .body(JSON.writeValueAsBytes(new TodayResponse(now.list().fetchedAt(), top(items, query, at),
                            popping(items, query, at))));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("today response could not be serialised", e);
        }
    }

    /** Most rules fit first, as the Jobs page's "Most rules fit" order. */
    static List<Item> top(List<Item> items, JobSearch.Query query, Instant now) {
        return JobSearch.run(items, new JobSearch.Query(query.titles(), null, query.country(), query.region(),
                query.city(), "fit", 1, TOP, null, query.hidden(), query.rules()), now).jobs();
    }

    /** The first step of {@link #LADDER} that applies and has postings. */
    static Popping popping(List<Item> items, JobSearch.Query query, Instant now) {
        boolean country = present(query.country());
        boolean within = country && (present(query.region()) || present(query.city()));
        for (Step step : LADDER) {
            if ((step.key().equals("7d-country") && !within) || (step.key().equals("7d-anywhere") && !country)) {
                continue;
            }
            boolean full = step.where() == Where.FULL;
            List<Item> found = JobSearch.run(items, new JobSearch.Query(step.titles() ? query.titles() : List.of(), null,
                    step.where() == Where.ANY ? null : query.country(), full ? query.region() : null,
                    full ? query.city() : null, "newest", 1, POPPING, step.hours(), query.hidden(), query.rules()), now).jobs();
            if (!found.isEmpty()) {
                return new Popping(step.key(), found);
            }
        }
        return new Popping("7d", List.of());
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    private static Kept parse(ResponseEntity<byte[]> answer) {
        try {
            return new Kept(answer.getHeaders().getETag(), JSON.readValue(answer.getBody(), JobResponse.class));
        } catch (IOException e) {
            throw new IllegalStateException("job list could not be read back", e);
        }
    }
}
