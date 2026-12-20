package design.seekfolio.ingest.adapters;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.ingest.SourceUnavailableException;
import design.seekfolio.shared.JacksonConfig;

/** What the three adapters share: reading JSON from a payload, and live.js's title and freshness filters. */
final class Payloads {

    private static final ObjectMapper JSON = JacksonConfig.hardenedMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private static final Pattern DESIGN = Pattern.compile("design", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_DESIGN = Pattern.compile(
            "engineer|instructional|learning design|recruiter|program manager|chip|silicon|asic|physical|mechanical|electrical",
            Pattern.CASE_INSENSITIVE);
    private static final long DAY_MILLIS = 86_400_000L;

    private Payloads() {
    }

    /** A parsed board list and the size in bytes of the response it came from. */
    record BoardDocument(JsonNode root, int bytes) {
        JsonNode get(String field) {
            return root.get(field);
        }
    }

    /** GET and parse a board's list. Any failure is the board being unavailable. */
    static BoardDocument getBoardDocument(PoliteHttpClient http, String url) {
        return readBoardDocument(() -> http.get(url, PoliteHttpClient.ResponseKind.LIST), url);
    }

    /** POST {@code jsonBody} to a board's list and parse the answer. Any failure is the board being unavailable. */
    static BoardDocument postBoardDocument(PoliteHttpClient http, String url, String jsonBody) {
        return readBoardDocument(() -> http.post(url, jsonBody, PoliteHttpClient.ResponseKind.LIST), url);
    }

    private static BoardDocument readBoardDocument(Supplier<PoliteHttpClient.Reply> request, String url) {
        String host = host(url);
        PoliteHttpClient.Reply reply;
        try {
            reply = request.get();
        } catch (SourceUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw SourceUnavailableException.noAnswer(host);
        }
        if (reply == null || reply.body() == null) {
            throw SourceUnavailableException.unreadable(host);
        }
        try {
            return new BoardDocument(JSON.readTree(reply.body()), reply.bytes());
        } catch (JsonProcessingException e) {
            throw SourceUnavailableException.unreadable(host);
        }
    }

    /** The postings array of a board document, or the board is unavailable. */
    static List<JsonNode> postingArray(JsonNode array, String url) {
        if (array == null || !array.isArray()) {
            throw SourceUnavailableException.unreadable(host(url));
        }
        List<JsonNode> out = new ArrayList<>();
        array.forEach(out::add);
        return out;
    }

    static List<JsonNode> list(JsonNode array) {
        List<JsonNode> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            array.forEach(out::add);
        }
        return out;
    }

    /** A scalar field as text, or null when absent, null or not a scalar. */
    static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode v = node.get(field);
        return v == null || !v.isValueNode() || v.isNull() ? null : v.asText();
    }

    static String firstNonEmpty(String a, String b) {
        return a != null && !a.isEmpty() ? a : b;
    }

    static String joinNonEmpty(String sep, List<String> parts) {
        return String.join(sep, parts.stream().filter(p -> p != null && !p.isEmpty()).toList());
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** A posting id: a JSON string or whole number. A boolean, fraction, object or null is no id. */
    static String idText(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v != null && (v.isTextual() || v.isIntegralNumber()) ? v.asText() : null;
    }

    static boolean safeId(String id) {
        return id != null && Board.SAFE_ID.matcher(id).matches();
    }

    /** live.js {@code isDesign}; JS turns a null title into the text "null", which has no "design". */
    static boolean isDesign(String title) {
        String t = title == null ? "null" : title;
        return DESIGN.matcher(t).find() && !NOT_DESIGN.matcher(t).find();
    }

    /** live.js {@code fresh}: posted within the last 24 hours, and not in the future. */
    static boolean fresh(Instant posted, Instant now) {
        if (posted == null) {
            return false;
        }
        long age = now.toEpochMilli() - posted.toEpochMilli();
        return age >= 0 && age <= DAY_MILLIS;
    }

    /** An ISO date-time (with or without an offset) or date; null when it is none of those. */
    static Instant instant(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(iso).toInstant();
        } catch (DateTimeParseException ignored) {
            // try the next shape
        }
        try {
            return LocalDateTime.parse(iso).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ignored) {
            // try the next shape
        }
        try {
            return LocalDate.parse(iso).atStartOfDay().toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    /**
     * The JSON text kept with a posting. Written from the parsed tree, so whitespace is
     * normalised and nothing else changes. Over the cap, or unwritable, it is {@code ""}.
     */
    static String rawPayload(JsonNode node) {
        try {
            String json = JSON.writeValueAsString(node);
            return json.length() > RawPosting.MAX_RAW_PAYLOAD ? "" : json;
        } catch (JsonProcessingException e) {
            return "";
        }
    }

    /** Greenhouse keeps the list entry and the detail together. */
    static String rawPayload(JsonNode list, JsonNode detail) {
        var merged = JSON.createObjectNode();
        merged.set("list", list);
        merged.set("detail", detail);
        return rawPayload(merged);
    }

    static JsonNode parse(String body) {
        try {
            return JSON.readTree(body);
        } catch (JsonProcessingException | RuntimeException e) {
            return null;
        }
    }

    static String host(String url) {
        String host = URI.create(url).getHost();
        return host == null ? "unknown host" : host;
    }
}
