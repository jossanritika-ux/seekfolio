package design.seekfolio.accounts;

/**
 * A mail could not be sent or was refused before sending.
 *
 * <p>The message never holds an address, a subject or a body, and the mail library's exception is
 * deliberately <strong>not</strong> attached as the cause: its message names the recipient, and a logger
 * that prints the cause chain would write it to the log. Only the cause's class name is kept.
 */
public class MailFailedException extends RuntimeException {

    public MailFailedException(String message) {
        super(message);
    }
}
