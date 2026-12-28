package design.seekfolio.jobs;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/jobs/{id}/keywords}: the phrases one open posting asks for, ranked against every open
 * posting ({@link KeywordService}), as {@code {"keywords":[{"phrase","score","section","kind","aliases"}],"openPostings":N}}.
 * Only the public posting is read: the Tailor page matches the keywords against the resume in the
 * browser, and nothing about the resume comes here.
 *
 * <p>The same rules as {@code GET /api/jobs/{id}}: a signed-in session (the security chain answers 401
 * before this class runs), the {@code seekfolio.api.rate-limit} budget per client address and per user,
 * the same id whitelist, the same {@code {"error":"not_found"}} for an unknown or closed posting, a weak
 * ETag with {@code If-None-Match}, and the same CORS rule.
 */
@RestController
@RequestMapping("/api/jobs")
@CrossOrigin(origins = "${seekfolio.api.cors-origin:http://localhost:8080}", methods = RequestMethod.GET,
        allowedHeaders = "If-None-Match", exposedHeaders = {"ETag", "Retry-After"})
public class JobKeywordsController {

    private static final ObjectMapper JSON = JacksonConfig.hardenedMapper();
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{1,100}$");

    private final KeywordService keywords;
    private final ApiProperties properties;
    private final RateLimiter limiter;
    private final RateLimiter userLimiter;

    public JobKeywordsController(KeywordService keywords, ApiProperties properties, Clock clock) {
        this.keywords = keywords;
        this.properties = properties;
        this.limiter = new RateLimiter(properties.rateLimit(), clock);
        this.userLimiter = new RateLimiter(properties.rateLimit(), clock);
    }

    @GetMapping("/{id}/keywords")
    public ResponseEntity<byte[]> keywords(
            @PathVariable("id") String id,
            HttpServletRequest request,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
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
        if (!ID.matcher(id).matches()) {
            return error(HttpStatus.BAD_REQUEST, "bad_id");
        }
        Optional<KeywordService.Result> result = keywords.keywordsOf(id);
        if (result.isEmpty()) {
            return error(HttpStatus.NOT_FOUND, "not_found");
        }
        byte[] body;
        try {
            body = JSON.writeValueAsBytes(result.get());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("keywords could not be serialised", e);
        }
        String etag = '"' + sha256Hex(body) + '"';
        if (matches(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag("W/" + etag).cacheControl(CacheControl.noCache()).build();
        }
        return ResponseEntity.ok().eTag("W/" + etag).cacheControl(CacheControl.noCache())
                .contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private static ResponseEntity<byte[]> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(("{\"error\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8));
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
}
