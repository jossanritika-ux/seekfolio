package design.seekfolio.ingest.adapters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.SourceUnavailableException;

/**
 * A {@link PoliteHttpClient} for tests. By default it serves {@code fixtures/raw/} the way
 * {@code the retired tools/capture-goldens.mjs} does (the query string is ignored, a missing Greenhouse
 * detail answers 404); a test can override single URLs. Every URL asked for is recorded.
 */
public final class StubHttp implements PoliteHttpClient {

    private static final Path RAW = Path.of("src/test/resources/fixtures/raw");
    private static final Pattern GH_LIST = Pattern.compile("^/v1/boards/([^/]+)/jobs$");
    private static final Pattern GH_JOB = Pattern.compile("^/v1/boards/([^/]+)/jobs/([^/]+)$");
    private static final Pattern ASHBY = Pattern.compile("^/posting-api/job-board/([^/]+)$");
    private static final Pattern WD_LIST = Pattern.compile("^/wday/cxs/([^/]+)/[^/]+/jobs$");
    private static final Pattern WD_JOB = Pattern.compile("^/wday/cxs/([^/]+)/[^/]+/job/.*_([A-Za-z0-9-]+)$");
    private static final Pattern LEVER = Pattern.compile("^/v0/postings/([^/]+)$");

    private final Map<String, Function<String, String>> overrides = new HashMap<>();
    private final Map<String, Function<String, String>> postOverrides = new HashMap<>();
    private final List<String> requests = new ArrayList<>();
    private final Map<String, ResponseKind> kinds = new HashMap<>();
    private final List<String> postBodies = new ArrayList<>();
    private final boolean fixtures;

    private StubHttp(boolean fixtures) {
        this.fixtures = fixtures;
    }

    /** Serves the recorded raw fixtures; anything not recorded is a 404. */
    public static StubHttp fixtures() {
        return new StubHttp(true);
    }

    /** Serves nothing but what a test registers; anything else is a 404. */
    public static StubHttp empty() {
        return new StubHttp(false);
    }

    /** Answers GET {@code url} (exact, query included) with {@code body}. */
    public StubHttp serve(String url, String body) {
        overrides.put(url, u -> body);
        return this;
    }

    /** Answers GET {@code url} with a failure. */
    public StubHttp fail(String url, int status) {
        overrides.put(url, u -> {
            throw new SourceUnavailableException(URI.create(u).getHost(), status);
        });
        return this;
    }

    /** Answers GET {@code url} with an arbitrary runtime failure (a client that leaks content in its message). */
    public StubHttp crash(String url, RuntimeException failure) {
        overrides.put(url, u -> {
            throw failure;
        });
        return this;
    }

    /** Answers POST {@code url} with {@code answer} applied to the request body. */
    public StubHttp servePost(String url, Function<String, String> answer) {
        postOverrides.put(url, answer);
        return this;
    }

    /** Answers POST {@code url} with a failure. */
    public StubHttp failPost(String url, int status) {
        postOverrides.put(url, b -> {
            throw new SourceUnavailableException(URI.create(url).getHost(), status);
        });
        return this;
    }

    /** The request bodies POSTed, in order. */
    public List<String> postBodies() {
        return List.copyOf(postBodies);
    }

    public List<String> requests() {
        return List.copyOf(requests);
    }

    /** The size limit each URL was last requested under. */
    public Map<String, ResponseKind> kinds() {
        return Map.copyOf(kinds);
    }

    private static Reply reply(String body) {
        return new Reply(body, body == null ? 0 : body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
    }

    @Override
    public Reply get(String url, ResponseKind kind) {
        requests.add(url);
        kinds.put(url, kind);
        Function<String, String> over = overrides.get(url);
        if (over != null) {
            return reply(over.apply(url));
        }
        return reply(read(url, fixtures ? fixtureFor(URI.create(url)) : null));
    }

    private static String read(String url, String file) {
        String host = URI.create(url).getHost();
        if (file == null || !Files.exists(RAW.resolve(file))) {
            throw new SourceUnavailableException(host, 404);
        }
        try {
            return Files.readString(RAW.resolve(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public Reply post(String url, String jsonBody, ResponseKind kind) {
        requests.add(url);
        kinds.put(url, kind);
        postBodies.add(jsonBody);
        Function<String, String> over = postOverrides.get(url);
        if (over != null) {
            return reply(over.apply(jsonBody));
        }
        return reply(read(url, fixtures ? fixtureFor(URI.create(url)) : null));
    }

    private static String fixtureFor(URI uri) {
        String path = uri.getPath();
        Matcher m;
        return switch (uri.getHost()) {
            case "boards-api.greenhouse.io" -> (m = GH_LIST.matcher(path)).matches()
                    ? "greenhouse-" + m.group(1) + "-list.json"
                    : (m = GH_JOB.matcher(path)).matches() ? "greenhouse-" + m.group(1) + "-job-" + m.group(2) + ".json" : null;
            case "api.ashbyhq.com" -> (m = ASHBY.matcher(path)).matches() ? "ashby-" + m.group(1) + ".json" : null;
            case "api.lever.co" -> (m = LEVER.matcher(path)).matches() ? "lever-" + m.group(1) + ".json" : null;
            default -> workdayFixture(uri.getHost(), path);
        };
    }

    /** {@code <host>.myworkdayjobs.com}: the list is one file per tenant, a detail is named by its requisition id. */
    private static String workdayFixture(String host, String path) {
        if (!host.endsWith(".myworkdayjobs.com")) {
            return null;
        }
        Matcher m = WD_LIST.matcher(path);
        if (m.matches()) {
            return "workday-" + m.group(1) + "-list.json";
        }
        m = WD_JOB.matcher(path);
        return m.matches() ? "workday-" + m.group(1) + "-detail-" + m.group(2) + ".json" : null;
    }
}
