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
 * {@code tools/capture-goldens.mjs} does (the query string is ignored, a missing Greenhouse
 * detail answers 404); a test can override single URLs. Every URL asked for is recorded.
 */
public final class StubHttp implements PoliteHttpClient {

    private static final Path RAW = Path.of("src/test/resources/fixtures/raw");
    private static final Pattern GH_LIST = Pattern.compile("^/v1/boards/([^/]+)/jobs$");
    private static final Pattern GH_JOB = Pattern.compile("^/v1/boards/([^/]+)/jobs/([^/]+)$");
    private static final Pattern ASHBY = Pattern.compile("^/posting-api/job-board/([^/]+)$");
    private static final Pattern LEVER = Pattern.compile("^/v0/postings/([^/]+)$");

    private final Map<String, Function<String, String>> overrides = new HashMap<>();
    private final List<String> requests = new ArrayList<>();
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

    public List<String> requests() {
        return List.copyOf(requests);
    }

    @Override
    public String getBody(String url) {
        requests.add(url);
        Function<String, String> over = overrides.get(url);
        if (over != null) {
            return over.apply(url);
        }
        String host = URI.create(url).getHost();
        String file = fixtures ? fixtureFor(URI.create(url)) : null;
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
    public String postJson(String url, String jsonBody) {
        throw new UnsupportedOperationException("no adapter under test posts");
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
            default -> null;
        };
    }
}
