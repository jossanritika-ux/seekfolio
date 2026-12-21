package design.seekfolio.ingest.adapters;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.BoardResult;
import design.seekfolio.ingest.JobFamilies;
import design.seekfolio.ingest.KnownPostings;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.ingest.SourceAdapter;

import static design.seekfolio.ingest.adapters.Payloads.*;

/**
 * Workday career sites ({@code server.py} {@code workday_jobs} and {@code SOURCES.workday} in live.js).
 * Three searches page through the site's own list feed; every posting whose list title fits the
 * search is read in full, and a posting whose full title is a design, software-engineer or manager
 * role is kept.
 *
 * <p>Requests are built from the board's validated host, tenant and site, with the posting's
 * {@code externalPath} appended only after it passes {@link #SAFE_PATH}; no URL the payload
 * supplies is ever requested. At most 6 list requests and {@link #MAX_CANDIDATES} detail requests
 * are made, one after another; pacing is the HTTP client's job.
 *
 * <p>The list carries no update stamp, so a posting already stored is not read again: the stable
 * requisition id inside {@code externalPath} (see {@link #lookupKey}) is looked up in the store
 * and a hit is reported unchanged. Re-reading stored postings now and then, to pick up edits, is
 * the scheduler's job (Task 7), not this adapter's. A path with no usable key is always read.
 */
public final class WorkdayAdapter implements SourceAdapter {

    /** Candidates read per board; anything past this, in search order, is left for the next crawl. */
    static final int MAX_CANDIDATES = 500;

    private static final int PAGE = 20;
    private static final Pattern SAFE_PATH = Pattern.compile("^/job/[A-Za-z0-9_\\-./%()~]{1,200}$");
    private static final Pattern ENCODED_TRAVERSAL = Pattern.compile("%(2e|2f|5c)", Pattern.CASE_INSENSITIVE);
    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
    private static final Pattern UNSAFE_ID_CHARS = Pattern.compile("[^A-Za-z0-9_-]");
    private static final Pattern UNITED_STATES = Pattern.compile("united states", Pattern.CASE_INSENSITIVE);
    private static final Pattern SOFTWARE_LIST = Pattern.compile("software.*(engineer|developer)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SOFTWARE = Pattern.compile("software.*\\b(engineer|developer)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MANAGER = Pattern.compile("\\bmanager\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DESIGN_LIST = Pattern.compile("design", Pattern.CASE_INSENSITIVE);

    /** Search words, the list title must match, and the result offsets to page through. */
    private record Search(String words, Pattern wanted, int[] offsets) {
    }

    private static final List<Search> SEARCHES = List.of(
            new Search("product designer", DESIGN_LIST, new int[] {0, 20}),
            new Search("software engineer", SOFTWARE_LIST, new int[] {0}),
            new Search("manager", MANAGER, new int[] {0}));

    private final PoliteHttpClient http;
    private final JobFamilies families;

    /** With the pre-families rule ({@link JobFamilies#legacy()}), which the parity tests rely on. */
    public WorkdayAdapter(PoliteHttpClient http) {
        this(http, JobFamilies.legacy());
    }

    public WorkdayAdapter(PoliteHttpClient http, JobFamilies families) {
        this.http = http;
        this.families = families;
    }

    @Override
    public String provider() {
        return "workday";
    }

    @Override
    public BoardResult fetch(Board board, KnownPostings known) {
        if (!provider().equals(board.provider())) {
            throw new IllegalArgumentException("not a workday board");
        }
        Board.Workday w = board.workday();
        String base = "https://" + w.host() + ".myworkdayjobs.com/wday/cxs/" + w.tenant() + "/" + w.site();

        long[] largestList = {0};
        Map<String, JsonNode> candidates = candidates(base + "/jobs", largestList);
        List<RawPosting> postings = new ArrayList<>();
        List<String> unchanged = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (Map.Entry<String, JsonNode> candidate : candidates.entrySet()) {
            String path = candidate.getKey();
            Optional<String> key = lookupKey(path);
            if (key.isPresent() && known.find(key.get()).isPresent()) {
                unchanged.add(key.get());
                continue;
            }
            JsonNode detail = fetchDetail(base + path);
            if (detail == null) {
                key.ifPresent(failed::add); // seen, not read: not closed, retried next crawl
                continue;
            }
            read(board, candidate.getValue(), detail).ifPresent(postings::add);
        }
        return new BoardResult(board, postings, unchanged, failed, largestList[0]);
    }

    /**
     * The id Workday puts at the end of {@code externalPath}, after the last underscore:
     * {@code /job/Seattle-WA/Product-Designer_R-123456} gives {@code R-123456}, which is the
     * {@code jobReqId} of the posting. A path that does not end that way (or a repost whose suffix
     * differs from the requisition id) gives no key or one the store never holds, and is read.
     */
    static Optional<String> lookupKey(String externalPath) {
        String last = externalPath.substring(externalPath.lastIndexOf('/') + 1);
        int underscore = last.lastIndexOf('_');
        if (underscore < 0) {
            return Optional.empty();
        }
        String key = last.substring(underscore + 1);
        return KEY.matcher(key).matches() ? Optional.of(key) : Optional.empty();
    }

    /**
     * Safe {@code externalPath}s, in search order, once each, with the list entry that named them;
     * {@code largestList[0]} is raised to the size of the largest list page read.
     */
    private Map<String, JsonNode> candidates(String listUrl, long[] largestList) {
        Map<String, JsonNode> paths = new LinkedHashMap<>();
        for (Search search : SEARCHES) {
            for (int offset : search.offsets()) {
                String body = "{\"appliedFacets\":{},\"limit\":" + PAGE + ",\"offset\":" + offset
                        + ",\"searchText\":\"" + search.words() + "\"}";
                BoardDocument doc = postBoardDocument(http, listUrl, body);
                largestList[0] = Math.max(largestList[0], doc.bytes());
                List<JsonNode> posts = list(doc.get("jobPostings"));
                for (JsonNode post : posts) {
                    String title = text(post, "title");
                    String path = text(post, "externalPath");
                    if (title != null && search.wanted().matcher(title).find() && safePath(path)
                            && paths.size() < MAX_CANDIDATES) {
                        paths.putIfAbsent(path, post);
                    }
                }
                if (posts.size() < PAGE) {
                    break;
                }
            }
        }
        return paths;
    }

    /** An {@code externalPath} that stays inside the site's own {@code /job/} pages. */
    static boolean safePath(String path) {
        return path != null && SAFE_PATH.matcher(path).matches() && !path.contains("..") && !path.contains("//")
                && !ENCODED_TRAVERSAL.matcher(path).find();
    }

    private JsonNode fetchDetail(String url) {
        try {
            JsonNode doc = parse(http.getBody(url, PoliteHttpClient.ResponseKind.DETAIL));
            return doc != null && doc.isObject() ? doc : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * The posting this adapter read from a stored payload (the {@code list} entry and {@code detail} document), with
     * no request and no title filter: the payload was kept because the posting was read. The board needs no
     * Workday address for this, since none is requested. Empty when the payload is not that shape.
     */
    public static Optional<RawPosting> reparse(Board board, String payload) {
        JsonNode stored = parse(payload);
        if (stored == null || !stored.path("detail").isObject()) {
            return Optional.empty();
        }
        return build(board, stored.path("list"), stored.get("detail"));
    }

    private Optional<RawPosting> read(Board board, JsonNode entry, JsonNode doc) {
        return build(board, entry, doc).filter(p -> loadable(p.title()));
    }

    private static Optional<RawPosting> build(Board board, JsonNode entry, JsonNode doc) {
        JsonNode info = doc.path("jobPostingInfo");
        String title = text(info, "title");
        String url = text(info, "externalUrl");
        String reqId = text(info, "jobReqId");
        if (blank(title) || blank(url) || blank(reqId)) {
            return Optional.empty();
        }
        String idPart = UNSAFE_ID_CHARS.matcher(reqId).replaceAll("");
        if (idPart.isEmpty()) {
            return Optional.empty();
        }
        String country = text(info.path("country"), "descriptor");
        String abroad = !blank(country) && !UNITED_STATES.matcher(country).find() ? country : "";
        List<String> parts = new ArrayList<>();
        parts.add(text(info, "location"));
        list(info.get("additionalLocations")).forEach(l -> parts.add(l.isValueNode() && !l.isNull() ? l.asText() : null));
        parts.add(abroad);
        return Optional.of(new RawPosting("wd-" + board.token() + "-" + idPart, board.source(), reqId, board.company(),
                title, joinNonEmpty("; ", parts), "", text(info, "startDate"), url, null, text(info, "jobDescription"),
                null, null, null, rawPayload(entry, doc), !abroad.isEmpty()));
    }

    /** live.js {@code loadable}: a role of an enabled family, a software engineer or developer, or a manager. */
    private boolean loadable(String title) {
        return families.matches(title) ||SOFTWARE.matcher(title).find() || MANAGER.matcher(title).find();
    }
}
