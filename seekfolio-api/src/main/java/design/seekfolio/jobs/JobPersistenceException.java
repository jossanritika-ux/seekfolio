package design.seekfolio.jobs;

/**
 * A write to the job store failed.
 *
 * <p>The message carries only the board source(s), the batch size and the
 * SQLState. The original exception is deliberately <strong>not</strong> attached
 * as the cause: PostgreSQL puts the whole failing row, {@code description_text}
 * included, in the error detail, and a logger that prints the cause chain would
 * write posting content to the log. Diagnose from the SQLState and the source.
 */
public class JobPersistenceException extends RuntimeException {

    public JobPersistenceException(String message) {
        super(message);
    }
}
