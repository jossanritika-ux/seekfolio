package design.seekfolio.jobs;

/**
 * A full-table read was not run, or was cancelled before it finished: too many were already in flight, or
 * this one ran past its statement timeout. The caller must answer with a degraded result, never a 500 —
 * keywords with "not available yet", a custom must-have skill with "not stated".
 *
 * <p>The message carries counts and class names only, as the whole of this package does: a driver error
 * can quote the failing statement and the row it was reading, which is posting text.
 */
public class ScanUnavailableException extends RuntimeException {

    public ScanUnavailableException(String message) {
        super(message);
    }
}
