package design.seekfolio.ingest;

/**
 * A board could not be read. The message carries the host and a status or reason, and nothing
 * the source sent: no body, no posting content, no URL path (which may hold a token).
 */
public class SourceUnavailableException extends RuntimeException {

    private final String host;

    public SourceUnavailableException(String host, int status) {
        super(host + " answered " + status);
        this.host = host;
    }

    private SourceUnavailableException(String host, String reason) {
        super(host + " " + reason);
        this.host = host;
    }

    /** Nothing came back: connection failure or timeout. */
    public static SourceUnavailableException noAnswer(String host) {
        return new SourceUnavailableException(host, "did not answer");
    }

    /** The host answered but the body was not the document the adapter expects. */
    public static SourceUnavailableException unreadable(String host) {
        return new SourceUnavailableException(host, "sent an unreadable body");
    }

    public String host() {
        return host;
    }
}
