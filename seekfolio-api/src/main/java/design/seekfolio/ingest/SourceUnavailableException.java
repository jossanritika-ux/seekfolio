package design.seekfolio.ingest;

/**
 * A board could not be read. The message carries the host and a status or reason, and nothing
 * the source sent: no body, no posting content, no URL path (which may hold a token).
 */
public class SourceUnavailableException extends RuntimeException {

    private final String host;
    private final int status;

    public SourceUnavailableException(String host, int status) {
        super(host + " answered " + status);
        this.host = host;
        this.status = status;
    }

    private SourceUnavailableException(String host, String reason) {
        super(host + " " + reason);
        this.host = host;
        this.status = 0;
    }

    /** Nothing came back: connection failure or timeout. */
    public static SourceUnavailableException noAnswer(String host) {
        return new SourceUnavailableException(host, "did not answer");
    }

    /** The host answered but the body was not the document the adapter expects. */
    public static SourceUnavailableException unreadable(String host) {
        return new SourceUnavailableException(host, "sent an unreadable body");
    }

    /** The client refused the request itself (host, scheme, address, robots.txt); nothing was sent. */
    public static SourceUnavailableException refused(String host) {
        return new SourceUnavailableException(host, "was refused by the client");
    }

    /** Too many recent failures: the client did not try. */
    public static SourceUnavailableException circuitOpen(String host) {
        return new SourceUnavailableException(host, "is suspended after repeated failures");
    }

    /** The body was longer than the limit and was abandoned. */
    public static SourceUnavailableException tooLarge(String host) {
        return new SourceUnavailableException(host, "sent a body over the size limit");
    }

    public String host() {
        return host;
    }

    /** The HTTP status the host answered, or {@code 0} when it gave none (no answer, refused, unreadable). */
    public int status() {
        return status;
    }
}
