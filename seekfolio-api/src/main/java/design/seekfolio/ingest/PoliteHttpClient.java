package design.seekfolio.ingest;

/**
 * The only way an adapter sends a request. The real implementation (rate limiting, robots.txt,
 * the host allow-list) arrives with the crawl; adapters are written and tested against this
 * interface alone. An implementation throws {@link SourceUnavailableException} for a non-2xx
 * answer or a failure to connect.
 *
 * <p>Every request says what kind of answer it expects, so the size limit that applies is always
 * a decision at the call site and never a default: there is no method without a {@link ResponseKind}.
 */
public interface PoliteHttpClient {

    /**
     * Which size limit a response is held to. A board's list may legitimately be tens of megabytes
     * (Ashby and Lever answer with every posting's full text); a single posting, a robots.txt or a
     * Hunter answer never is. {@link #DETAIL} is for everything that is not the list of a board.
     */
    enum ResponseKind {
        /** The list of a board: {@code seekfolio.ingest.http.max-list-response-size}. */
        LIST,
        /** Anything else: {@code seekfolio.ingest.http.max-detail-response-size}. */
        DETAIL
    }

    /**
     * A response body and its size in bytes on the wire (chunk framing excluded, before decoding),
     * so a caller can see how close a board is to its limit.
     */
    record Reply(String body, int bytes) {
    }

    /** A GET, answered with the body and its size. */
    Reply get(String url, ResponseKind kind);

    /** A POST of {@code jsonBody}, answered with the body and its size. */
    Reply post(String url, String jsonBody, ResponseKind kind);

    /** The response body of a GET, as UTF-8 text. */
    default String getBody(String url, ResponseKind kind) {
        return get(url, kind).body();
    }

    /** The response body of a POST of {@code jsonBody}, as UTF-8 text. */
    default String postJson(String url, String jsonBody, ResponseKind kind) {
        return post(url, jsonBody, kind).body();
    }
}
