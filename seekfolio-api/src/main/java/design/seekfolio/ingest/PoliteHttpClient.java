package design.seekfolio.ingest;

/**
 * The only way an adapter sends a request. The real implementation (rate limiting, robots.txt,
 * the host allow-list) arrives with the crawl; adapters are written and tested against this
 * interface alone. An implementation throws {@link SourceUnavailableException} for a non-2xx
 * answer or a failure to connect.
 */
public interface PoliteHttpClient {

    /** The response body of a GET, as UTF-8 text. */
    String getBody(String url);

    /** The response body of a POST of {@code jsonBody}, as UTF-8 text. */
    String postJson(String url, String jsonBody);
}
