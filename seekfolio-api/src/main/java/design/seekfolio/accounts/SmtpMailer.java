package design.seekfolio.accounts;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * The production mailer: one message through the configured SMTP account. Every address,
 * subject and header is checked for line breaks first (header injection); a refused or failed send
 * raises {@link MailFailedException}, whose message carries no address and no body.
 */
@Component
@Profile("prod")
class SmtpMailer implements Mailer {

    /** Headers the mailer sets itself; a caller must not replace them. */
    private static final Set<String> RESERVED = Set.of("from", "to", "cc", "bcc", "reply-to", "sender", "subject",
            "date", "message-id", "mime-version", "content-type", "content-transfer-encoding");

    private final JavaMailSender sender;
    private final String from;

    SmtpMailer(JavaMailSender sender, MailProperties properties) {
        this.sender = sender;
        this.from = properties.from();
    }

    @Override
    public void send(MailMessage message) {
        MimeMessage mime;
        try {
            checkLine(message.to());
            checkLine(message.subject());
            mime = sender.createMimeMessage();
            mime.setFrom(plainAddress(from));
            mime.setRecipient(MimeMessage.RecipientType.TO, plainAddress(message.to()));
            mime.setSubject(message.subject(), "UTF-8");
            String text = message.textBody() == null ? "" : message.textBody();
            if (message.htmlBody() == null) {
                mime.setText(text, "UTF-8");
            } else {
                // The last part is the preferred one; a client that shows no HTML falls back to the text.
                MimeBodyPart plain = new MimeBodyPart();
                plain.setText(text, "UTF-8");
                MimeBodyPart html = new MimeBodyPart();
                html.setText(message.htmlBody(), "UTF-8", "html");
                mime.setContent(new MimeMultipart("alternative", plain, html));
            }
            for (Map.Entry<String, String> header : message.headers().entrySet()) {
                mime.setHeader(headerName(header.getKey()), headerValue(header.getValue()));
            }
        } catch (MessagingException | IllegalArgumentException e) {
            throw new MailFailedException("mail refused before sending: " + e.getClass().getSimpleName());
        }
        try {
            sender.send(mime);
        } catch (MailException e) {
            throw new MailFailedException("mail not sent: " + e.getClass().getSimpleName());
        }
    }

    /** Exactly one bare address ({@code a@b.test}): no display name, no list, no comment, no line break. */
    static InternetAddress plainAddress(String value) throws AddressException {
        checkLine(value);
        InternetAddress address = new InternetAddress(value, true);
        if (address.getPersonal() != null || !value.equals(address.getAddress()) || address.getAddress().indexOf('@') < 1) {
            throw new AddressException("not a bare address");
        }
        return address;
    }

    private static void checkLine(String value) {
        if (value == null || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0 || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("line break or missing value");
        }
    }

    private static String headerName(String name) {
        if (name == null || name.isEmpty() || !name.chars().allMatch(c -> c > 32 && c < 127 && c != ':')
                || RESERVED.contains(name.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("bad header name");
        }
        return name;
    }

    /** Printable ASCII (and tab) only: a header carries URLs and tokens, and nothing here encodes non-ASCII. */
    private static String headerValue(String value) {
        if (value == null || !value.chars().allMatch(c -> c == '\t' || (c >= 32 && c < 127))) {
            throw new IllegalArgumentException("bad header value");
        }
        return value;
    }
}
