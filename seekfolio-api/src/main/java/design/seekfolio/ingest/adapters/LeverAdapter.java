package design.seekfolio.ingest.adapters;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.BoardResult;
import design.seekfolio.ingest.HtmlToText;
import design.seekfolio.ingest.JobFamilies;
import design.seekfolio.ingest.KnownPostings;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.ingest.SourceAdapter;
import design.seekfolio.ingest.StructuredPay;
import design.seekfolio.jobs.Salary;

import static design.seekfolio.ingest.adapters.Payloads.*;

/** {@code SOURCES.lever} in live.js: one request for the whole board, descriptions included. */
public final class LeverAdapter implements SourceAdapter {

    private final PoliteHttpClient http;
    private final Clock clock;
    private final JobFamilies families;

    /** With the pre-families rule ({@link JobFamilies#legacy()}), which the parity tests rely on. */
    public LeverAdapter(PoliteHttpClient http, Clock clock) {
        this(http, clock, JobFamilies.legacy());
    }

    public LeverAdapter(PoliteHttpClient http, Clock clock, JobFamilies families) {
        this.http = http;
        this.clock = clock;
        this.families = families;
    }

    @Override
    public String provider() {
        return "lever";
    }

    @Override
    public BoardResult fetch(Board board, KnownPostings known) {
        if (!provider().equals(board.provider())) {
            throw new IllegalArgumentException("not a lever board");
        }
        String url = "https://api.lever.co/v0/postings/" + board.token() + "?mode=json";
        BoardDocument document = getBoardDocument(http, url);
        List<JsonNode> jobs = postingArray(document.root(), url);
        Instant now = clock.instant();
        List<RawPosting> postings = new ArrayList<>();
        for (JsonNode j : jobs) {
            JsonNode createdNode = j.get("createdAt");
            Long created = createdNode != null && createdNode.isNumber() ? createdNode.asLong() : null;
            boolean fresh = families.legacyFreshExtras() && created != null && fresh(Instant.ofEpochMilli(created), now);
            if (!(families.matches(text(j, "text")) || fresh)) {
                continue;
            }
            read(board, j).ifPresent(postings::add);
        }
        return new BoardResult(board, postings, List.of(), List.of(), document.bytes());
    }

    /** The posting this adapter read from a stored payload (the board's posting object); no request, no filter. */
    public static Optional<RawPosting> reparse(Board board, String payload) {
        JsonNode j = parse(payload);
        return j == null || !j.isObject() ? Optional.empty() : read(board, j);
    }

    private static Optional<RawPosting> read(Board board, JsonNode j) {
        JsonNode createdNode = j.get("createdAt");
        Long created = createdNode != null && createdNode.isNumber() ? createdNode.asLong() : null;
        String id = idText(j, "id");
        String title = text(j, "text");
        String hostedUrl = text(j, "hostedUrl");
        if (!safeId(id) || blank(title) || blank(hostedUrl)) {
            return Optional.empty();
        }
        String wp = text(j, "workplaceType");
        String workplace = "unspecified".equals(wp) || wp == null ? "" : wp;
        String location = text(j.path("categories"), "location");
        return Optional.of(new RawPosting("lv-" + board.token() + "-" + id, board.source(), id, board.company(), title,
                location == null ? "" : location, workplace, created == null ? null : Long.toString(created),
                hostedUrl, plainText(j), null, pay(j), null, text(j, "country"), rawPayload(j)));
    }

    /** live.js: the plain description, each list as {@code text\n} plus its converted content, then the additional text. */
    private static String plainText(JsonNode j) {
        List<String> parts = new ArrayList<>();
        parts.add(text(j, "descriptionPlain"));
        for (JsonNode l : list(j.get("lists"))) {
            String t = text(l, "text");
            parts.add((t == null ? "undefined" : t) + "\n" + HtmlToText.convert(text(l, "content")));
        }
        parts.add(text(j, "additionalPlain"));
        return joinNonEmpty("\n\n", parts);
    }

    /** The structured salary range, honouring its currency and interval; none when unusable. */
    private static Salary pay(JsonNode j) {
        JsonNode r = j.get("salaryRange");
        if (r == null || !r.isObject() || !r.hasNonNull("min") || !r.hasNonNull("max")) {
            return null;
        }
        return StructuredPay.lever(text(r, "currency"), text(r, "interval"),
                r.get("min").decimalValue(), r.get("max").decimalValue()).orElse(null);
    }
}
