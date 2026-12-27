package design.seekfolio.accounts;

import java.util.Map;

/** Sends one email: plain text, with an optional HTML alternative. Production sends through SMTP; development writes to the console. */
public interface Mailer {

    void send(MailMessage message);

    /**
     * @param to       the recipient address
     * @param subject  the subject line
     * @param textBody the plain-text body
     * @param headers  extra headers (for example {@code List-Unsubscribe}); may be empty
     * @param htmlBody the same message as HTML, or {@code null} for plain text only
     */
    record MailMessage(String to, String subject, String textBody, Map<String, String> headers, String htmlBody) {

        public MailMessage {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
        }

        MailMessage(String to, String subject, String textBody, Map<String, String> headers) {
            this(to, subject, textBody, headers, null);
        }

        /** The address and body are private: a logger that prints the whole message prints neither. */
        @Override
        public String toString() {
            return "MailMessage[subject=" + subject + "]";
        }
    }
}
