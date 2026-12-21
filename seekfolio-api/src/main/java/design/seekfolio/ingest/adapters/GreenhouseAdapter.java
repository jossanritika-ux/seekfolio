package design.seekfolio.ingest.adapters;

import java.math.BigDecimal;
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
import design.seekfolio.ingest.KnownPosting;
import design.seekfolio.ingest.KnownPostings;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.ingest.SourceAdapter;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;

import static design.seekfolio.ingest.adapters.Payloads.*;

/**
 * {@code SOURCES.greenhouse} in live.js: the board list, then one detail request per posting
 * whose title fits an enabled job family. A detail request is skipped when the
 * list's {@code updated_at} equals the stored one: nothing changed, so there is nothing to read.
 * Every URL is built from the board token and a validated numeric-or-slug id.
 */
public final class GreenhouseAdapter implements SourceAdapter {

    private static final int FRESH_NON_DESIGN_LIMIT = 15;
    private static final long MIN_PAY_CENTS = 3_000_000L;
    private static final long MAX_PAY_CENTS = 100_000_000_000_000L;

    private final PoliteHttpClient http;
    private final Clock clock;
    private final JobFamilies families;

    /** With the pre-families rule ({@link JobFamilies#legacy()}), which the parity tests rely on. */
    public GreenhouseAdapter(PoliteHttpClient http, Clock clock) {
        this(http, clock, JobFamilies.legacy());
    }

    public GreenhouseAdapter(PoliteHttpClient http, Clock clock, JobFamilies families) {
        this.http = http;
        this.clock = clock;
        this.families = families;
    }

    @Override
    public String provider() {
        return "greenhouse";
    }

    @Override
    public BoardResult fetch(Board board, KnownPostings known) {
        if (!provider().equals(board.provider())) {
            throw new IllegalArgumentException("not a greenhouse board");
        }
        String root = "https://boards-api.greenhouse.io/v1/boards/" + board.token() + "/jobs";
        BoardDocument doc = getBoardDocument(http, root);
        List<JsonNode> all = postingArray(doc.get("jobs"), root);
        Instant now = clock.instant();

        List<JsonNode> chosen = new ArrayList<>(all.stream().filter(j -> families.matches(text(j, "title"))).toList());
        if (families.legacyFreshExtras()) {
            chosen.addAll(all.stream()
                    .filter(j -> !families.matches(text(j, "title")) && fresh(instant(text(j, "first_published")), now))
                    .limit(FRESH_NON_DESIGN_LIMIT).toList());
        }

        List<RawPosting> postings = new ArrayList<>();
        List<String> unchanged = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (JsonNode entry : chosen) {
            String id = idText(entry, "id");
            if (!safeId(id)) {
                continue; // never build a request from an id the payload controls
            }
            Instant listUpdated = instant(text(entry, "updated_at"));
            Optional<KnownPosting> stored = known.find(id);
            if (listUpdated != null && stored.isPresent() && listUpdated.equals(stored.get().sourceUpdatedAt())) {
                unchanged.add(id);
                continue;
            }
            Optional<JsonNode> detail = fetchDetail(root, id);
            if (detail.isEmpty()) {
                failed.add(id); // seen, not read: not closed, retried next crawl
                continue;
            }
            readDetail(board, id, entry, detail.get(), listUpdated).ifPresent(postings::add);
        }
        return new BoardResult(board, postings, unchanged, failed, doc.bytes());
    }

    /** The detail document, or empty when the request failed or the body is not JSON. A closed job answers 404; live.js skips it too. */
    private Optional<JsonNode> fetchDetail(String root, String id) {
        try {
            return Optional.ofNullable(parse(http.getBody(root + "/" + id + "?pay_transparency=true",
                    PoliteHttpClient.ResponseKind.DETAIL)));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /**
     * The posting this adapter read from a stored payload (the {@code list} entry and {@code detail}
     * document {@link Payloads#rawPayload(JsonNode, JsonNode)} keeps), with no request and no filter:
     * the payload was kept because the posting was read. Empty when the payload is not that shape.
     */
    public static Optional<RawPosting> reparse(Board board, String sourceJobId, String payload) {
        JsonNode stored = parse(payload);
        if (stored == null || !stored.path("detail").isObject()) {
            return Optional.empty();
        }
        JsonNode entry = stored.path("list");
        return readDetail(board, sourceJobId, entry, stored.get("detail"), instant(text(entry, "updated_at")));
    }

    private static Optional<RawPosting> readDetail(Board board, String id, JsonNode entry, JsonNode j, Instant listUpdated) {
        String title = text(j, "title");
        String url = text(j, "absolute_url");
        if (blank(title) || blank(url)) {
            return Optional.empty();
        }
        String location = text(j.path("location"), "name");
        // live.js: toText(parse(j.content).body.textContent) - one decode, then the HTML conversion.
        String html = HtmlToText.textContent(text(j, "content"));
        return Optional.of(new RawPosting("gh-" + board.token() + "-" + id, board.source(), id, board.company(),
                title, location == null ? "" : location, "",
                firstNonEmpty(text(j, "first_published"), text(j, "updated_at")), url, null, html, pay(j),
                listUpdated, null, rawPayload(entry, j)));
    }

    /** The first USD range of at least $30,000 a year that is a sane range. */
    private static Salary pay(JsonNode j) {
        for (JsonNode p : list(j.get("pay_input_ranges"))) {
            long min = p.path("min_cents").asLong();
            long max = p.path("max_cents").asLong();
            // Never emit an inverted or unbounded range: the normalizer would drop it, so do not send it.
            if ("USD".equals(text(p, "currency_type")) && min >= MIN_PAY_CENTS && max >= min && max < MAX_PAY_CENTS) {
                return new Salary(BigDecimal.valueOf(min, 2), BigDecimal.valueOf(max, 2), "USD", PayPeriod.YEAR);
            }
        }
        return null;
    }
}
