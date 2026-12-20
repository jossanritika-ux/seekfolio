package design.seekfolio.ingest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;

/**
 * TEST-ONLY bridge from a recorded raw job-board payload to {@link RawPosting}.
 *
 * <p>Task 5 has no adapters yet, so this stands in for them: it reads exactly the
 * fields {@code SOURCES.greenhouse / ashby / lever} read in live.js (including the
 * {@code isDesign}/{@code fresh} filtering, so the same postings come out), and maps
 * them the way an adapter will. <strong>Task 6 deletes this class</strong> and rewires
 * {@link NormalizerParityTest} through the real adapters.
 *
 * <p>The clock is frozen at the instant {@code tools/capture-goldens.mjs} freezes.
 */
final class RawFixtureReader {

    static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path RAW = Path.of("src/test/resources/fixtures/raw");
    /** BOARDS in live.js names these; any other token (the edge cases) is its own company name. */
    private static final Map<String, String> COMPANY = Map.of("figma", "Figma", "linear", "Linear");

    private static final Pattern DESIGN = Pattern.compile("design", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_DESIGN = Pattern.compile(
            "engineer|instructional|learning design|recruiter|program manager|chip|silicon|asic|physical|mechanical|electrical",
            Pattern.CASE_INSENSITIVE);

    private RawFixtureReader() {
    }

    /** {@code board} is the fixture name without extension, e.g. {@code greenhouse-figma}. */
    static List<RawPosting> read(String board) {
        int dash = board.indexOf('-');
        String provider = board.substring(0, dash);
        String token = board.substring(dash + 1);
        String company = COMPANY.getOrDefault(token, token);
        return switch (provider) {
            case "greenhouse" -> greenhouse(token, company);
            case "ashby" -> ashby(token, company);
            case "lever" -> lever(token, company);
            default -> throw new IllegalArgumentException(board);
        };
    }

    private static List<RawPosting> greenhouse(String token, String company) {
        List<JsonNode> all = list(tree("greenhouse-" + token + "-list.json").get("jobs"));
        List<JsonNode> chosen = new ArrayList<>(all.stream().filter(j -> isDesign(text(j, "title"))).toList());
        chosen.addAll(all.stream()
                .filter(j -> !isDesign(text(j, "title")) && fresh(text(j, "first_published")))
                .limit(15).toList());
        List<RawPosting> out = new ArrayList<>();
        for (JsonNode entry : chosen) {
            Path detail = RAW.resolve("greenhouse-" + token + "-job-" + entry.get("id").asText() + ".json");
            if (!Files.exists(detail)) {
                continue; // a closed job answers 404 and live.js skips it (Promise.allSettled)
            }
            JsonNode j = read(detail);
            Salary pay = null;
            for (JsonNode p : list(j.get("pay_input_ranges"))) {
                // Never emit an inverted or unbounded range: the normalizer would drop it, the reader should not send it.
                if ("USD".equals(text(p, "currency_type")) && p.path("min_cents").asLong() >= 3_000_000L
                        && p.path("max_cents").asLong() >= p.path("min_cents").asLong()
                        && p.path("max_cents").asLong() < 100_000_000_000_000L) {
                    pay = new Salary(BigDecimal.valueOf(p.get("min_cents").asLong(), 2), BigDecimal.valueOf(p.get("max_cents").asLong(), 2), "USD", PayPeriod.YEAR);
                    break;
                }
            }
            String posted = firstNonEmpty(text(j, "first_published"), text(j, "updated_at"));
            // live.js: toText(parse(j.content).body.textContent) - one decode, then the HTML conversion.
            String html = HtmlToText.textContent(text(j, "content"));
            out.add(new RawPosting("gh-" + token + "-" + j.get("id").asText(), "greenhouse:" + token,
                    j.get("id").asText(), company, text(j, "title"), text(j.path("location"), "name") == null ? ""
                            : text(j.path("location"), "name"), "", posted, text(j, "absolute_url"), null, html, pay,
                    instantOrNull(text(entry, "updated_at")),
                    null)); // the Greenhouse payload has no structured country (only office names)
        }
        return out;
    }

    private static List<RawPosting> ashby(String token, String company) {
        List<RawPosting> out = new ArrayList<>();
        for (JsonNode j : list(tree("ashby-" + token + ".json").get("jobs"))) {
            boolean keep = (isDesign(text(j, "title")) || fresh(text(j, "publishedAt")))
                    && !(j.has("isListed") && j.get("isListed").isBoolean() && !j.get("isListed").asBoolean());
            if (!keep) {
                continue;
            }
            List<String> places = new ArrayList<>();
            places.add(text(j, "location"));
            for (JsonNode s : list(j.get("secondaryLocations"))) {
                places.add(text(s, "location"));
            }
            String workplace = firstNonEmpty(text(j, "workplaceType"), j.path("isRemote").asBoolean() ? "Remote" : "");
            String plain = text(j, "descriptionPlain");
            out.add(new RawPosting("as-" + token + "-" + text(j, "id"), "ashby:" + token, text(j, "id"), company,
                    text(j, "title"), joinNonEmpty("; ", places), workplace, text(j, "publishedAt"),
                    text(j, "jobUrl"), plain, text(j, "descriptionHtml"), null, null,
                    // Ashby gives a country NAME (postalAddress.addressCountry); "European Union" resolves to none.
                    CountryResolver.resolve(text(j.path("address").path("postalAddress"), "addressCountry")).orElse(null)));
        }
        return out;
    }

    private static List<RawPosting> lever(String token, String company) {
        List<RawPosting> out = new ArrayList<>();
        for (JsonNode j : list(tree("lever-" + token + ".json"))) {
            Long created = j.hasNonNull("createdAt") ? j.get("createdAt").asLong() : null;
            if (!(isDesign(text(j, "text")) || (created != null && freshMillis(created)))) {
                continue;
            }
            String wp = text(j, "workplaceType");
            String workplace = "unspecified".equals(wp) ? "" : wp == null ? "" : wp;
            List<String> parts = new ArrayList<>();
            parts.add(text(j, "descriptionPlain"));
            for (JsonNode l : list(j.get("lists"))) {
                String t = text(l, "text");
                parts.add((t == null ? "undefined" : t) + "\n" + HtmlToText.convert(text(l, "content")));
            }
            parts.add(text(j, "additionalPlain"));
            JsonNode r = j.get("salaryRange");
            // Extended on purpose (Task 5b): honour currency and interval; otherwise no stated pay.
            Salary pay = r != null && r.isObject() && r.hasNonNull("min") && r.hasNonNull("max")
                    ? StructuredPay.lever(text(r, "currency"), text(r, "interval"),
                            r.get("min").decimalValue(), r.get("max").decimalValue()).orElse(null)
                    : null;
            out.add(new RawPosting("lv-" + token + "-" + text(j, "id"), "lever:" + token, text(j, "id"), company,
                    text(j, "text"), text(j.path("categories"), "location") == null ? ""
                            : text(j.path("categories"), "location"),
                    workplace, created == null ? null : Long.toString(created), text(j, "hostedUrl"),
                    joinNonEmpty("\n\n", parts), null, pay, null, text(j, "country")));
        }
        return out;
    }

    /** {@code isDesign} in live.js; JS coerces a null title to the string "null", which has no "design". */
    private static boolean isDesign(String title) {
        String t = title == null ? "null" : title;
        return DESIGN.matcher(t).find() && !NOT_DESIGN.matcher(t).find();
    }

    private static boolean fresh(String posted) {
        Instant at = instantOrNull(posted);
        return at != null && freshMillis(at.toEpochMilli());
    }

    private static boolean freshMillis(long postedMillis) {
        long age = NOW.toEpochMilli() - postedMillis;
        return age >= 0 && age <= 864_00000L;
    }

    private static Instant instantOrNull(String iso) {
        return iso == null ? null : OffsetDateTime.parse(iso).toInstant();
    }

    private static JsonNode tree(String file) {
        return read(RAW.resolve(file));
    }

    private static JsonNode read(Path path) {
        try {
            return JSON.readTree(Files.readString(path));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<JsonNode> list(JsonNode array) {
        List<JsonNode> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            array.forEach(out::add);
        }
        return out;
    }

    /** A JSON string field, or null when absent or null. */
    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static String firstNonEmpty(String a, String b) {
        return a != null && !a.isEmpty() ? a : b;
    }

    private static String joinNonEmpty(String sep, List<String> parts) {
        return String.join(sep, parts.stream().filter(p -> p != null && !p.isEmpty()).toList());
    }

    static Stream<String> boards() {
        try (Stream<Path> files = Files.list(RAW)) {
            return files.map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith(".json"))
                    .map(n -> n.replaceFirst("-list\\.json$", "").replaceFirst("\\.json$", ""))
                    .filter(n -> !n.matches("greenhouse-.+-job-\\d+"))
                    .sorted().toList().stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
