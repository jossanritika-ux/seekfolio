package design.seekfolio.accounts;

import java.util.Map;

/** Sends one plain-text email. Production sends through SMTP; development writes to the console. */
public interface Mailer {

    void send(MailMessage message);

    /**
     * @param to       the recipient address
     * @param subject  the subject line
     * @param textBody the plain-text body
     * @param headers  extra headers (for example {@code List-Unsubscribe}); may be empty
     */
    record MailMessage(String to, String subject, String textBody, Map<String, String> headers) {

        public MailMessage {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
        }

        /** The address and body are private: a logger that prints the whole message prints neither. */
        @Override
        public String toString() {
            return "MailMessage[subject=" + subject + "]";
        }
    }
}
