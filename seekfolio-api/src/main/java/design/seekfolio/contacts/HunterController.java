package design.seekfolio.contacts;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.SourceUnavailableException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Port of {@code hiring_team} in seekfolio-prototype/server.py: looks up the verified design and
 * recruiting contacts of one allow-listed company on Hunter, so the key never reaches the browser.
 *
 * <p>Off unless {@code seekfolio.contacts.enabled}. While off, or with no key, it answers
 * {@code 503 no_key} and sends nothing, so no search credit is spent. The error keys are the ones
 * live.js {@code PROBLEMS} knows: no_key, bad_key, quota, rate_limit. The answers are cached in
 * memory per domain (as the prototype does); the persistent cache belongs to the slice that
 * switches this on.
 */
@RestController
@RequestMapping("/api/hunter")
public class HunterController {

    /** The companies live.js can ask about, exactly the prototype's DOMAINS. */
    static final Set<String> DOMAINS = Set.of(
            "figma.com", "airbnb.com", "duolingo.com", "asana.com", "pinterest.com", "reddit.com",
            "linear.app", "ramp.com", "notion.so", "spotify.com", "salesforce.com", "expediagroup.com",
            "stripe.com", "databricks.com", "cloudflare.com", "discord.com", "instacart.com", "lyft.com",
            "dropbox.com", "gitlab.com", "coinbase.com", "anthropic.com", "datadoghq.com", "mongodb.com");

    private static final String SEARCH = "https://api.hunter.io/v2/domain-search?";
    private static final Pattern ANSWERED = Pattern.compile(" answered (\\d{3})$");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ContactsProperties properties;
    private final ObjectProvider<PoliteHttpClient> http;
    private final Map<String, Map<String, Object>> cache = new ConcurrentHashMap<>();

    public HunterController(ContactsProperties properties, ObjectProvider<PoliteHttpClient> http) {
        this.properties = properties;
        this.http = http;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> hiringTeam(
            @RequestHeader(value = "X-SeekFolio", required = false) String marker,
            @RequestParam(value = "domain", defaultValue = "") String domain) {
        // The custom header stops other websites from spending searches.
        if (!"1".equals(marker)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (!DOMAINS.contains(domain)) {
            return error(HttpStatus.BAD_REQUEST, "unknown_domain", null);
        }
        String key = properties.hunterApiKey();
        if (!properties.enabled() || key.isEmpty()) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "no_key", null);
        }
        Map<String, Object> cached = cache.get(domain);
        if (cached != null) {
            return ResponseEntity.ok(cached);
        }
        PoliteHttpClient client = http.getIfAvailable();
        if (client == null) {
            return error(HttpStatus.BAD_GATEWAY, "unreachable", null);
        }
        String body;
        try {
            // PoliteHttpClient carries no headers, so the key goes in the query string (Hunter accepts it
            // there). SourceUnavailableException never includes the URL, so it cannot leak into a log.
            body = client.getBody(SEARCH + "domain=" + enc(domain) + "&department=" + enc("design,hr")
                    + "&verification_status=valid&limit=10&api_key=" + enc(key));
        } catch (SourceUnavailableException e) {
            Matcher status = ANSWERED.matcher(String.valueOf(e.getMessage()));
            if (!status.find()) {
                return error(HttpStatus.BAD_GATEWAY, "unreachable", null);
            }
            int code = Integer.parseInt(status.group(1));
            String name = switch (code) {
                case 401 -> "bad_key";
                case 403 -> "rate_limit";
                case 429 -> "quota";
                default -> "hunter_error";
            };
            return error(HttpStatus.BAD_GATEWAY, name, code);
        } catch (RuntimeException e) {
            return error(HttpStatus.BAD_GATEWAY, "unreachable", null);
        }
        JsonNode data;
        try {
            data = JSON.readTree(body).path("data");
        } catch (Exception e) {
            return error(HttpStatus.BAD_GATEWAY, "unreachable", null);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("domain", domain);
        result.put("people", people(data.path("emails")));
        result.put("test", "test-api-key".equals(key));
        cache.put(domain, result);
        return ResponseEntity.ok(result);
    }

    /** Verified, personal addresses only. */
    private static List<Map<String, Object>> people(JsonNode emails) {
        List<Map<String, Object>> people = new ArrayList<>();
        for (JsonNode p : emails) {
            JsonNode verification = p.path("verification");
            if (!"valid".equals(verification.path("status").asText(null)) || !"personal".equals(p.path("type").asText(null))) {
                continue;
            }
            List<String> sources = new ArrayList<>();
            for (JsonNode s : p.path("sources")) {
                String uri = text(s, "uri");
                if (uri.startsWith("https://") && sources.size() < 2) {
                    sources.add(uri);
                }
            }
            Map<String, Object> person = new LinkedHashMap<>();
            person.put("name", (text(p, "first_name") + " " + text(p, "last_name")).strip());
            person.put("email", p.path("value").isTextual() ? p.path("value").asText() : null);
            person.put("position", text(p, "position"));
            person.put("department", text(p, "department"));
            person.put("confidence", p.path("confidence").isNumber() ? p.path("confidence").numberValue() : null);
            person.put("checked", verification.path("date").isTextual() ? verification.path("date").asText() : null);
            person.put("sources", sources);
            people.add(person);
        }
        return people;
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).isTextual() ? node.path(field).asText() : "";
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String key, Integer upstream) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", key);
        if (upstream != null) {
            body.put("status", upstream);
        }
        return ResponseEntity.status(status).body(body);
    }
}
