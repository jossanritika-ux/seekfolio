package design.seekfolio.accounts;

/**
 * An accounts operation failed in the store.
 *
 * <p>The message names the operation and the SQLState, never an address, a token or a session id, and
 * the driver's exception is deliberately <strong>not</strong> attached as the cause: PostgreSQL puts
 * the failing row (the email address) in the error detail, and a logger that prints the cause chain
 * would write it to the log.
 */
public class AccountException extends RuntimeException {

    public AccountException(String message) {
        super(message);
    }
}
