package design.seekfolio.accounts;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@link SmtpMailer} against a capturing sender: nothing here opens a network connection. */
class SmtpMailerTest {

    private static final String TO = "canary-to@example.com";
    private static final String BODY = "open https://seekfolio.test/api/auth/email/verify?token=CANARY-LINK";

    /** Captures what would be sent, or fails the way a real SMTP error does (naming the recipient). */
    private static final class CapturingSender extends JavaMailSenderImpl {
        final List<MimeMessage> sent = new ArrayList<>();
        boolean fail;

        @Override
        public void send(MimeMessage... messages) {
            if (fail) {
                throw new MailSendException("550 rejected canary-to@example.com: CANARY-LINK");
            }
            sent.addAll(List.of(messages));
        }
    }

    private final CapturingSender sender = new CapturingSender();
    private final SmtpMailer mailer = new SmtpMailer(sender,
            new MailProperties("no-reply@seekfolio.org", "smtp.test", 587, "u", "p", true));

    private static Mailer.MailMessage mail(String to, String subject, Map<String, String> headers) {
        return new Mailer.MailMessage(to, subject, BODY, headers);
    }

    @Test
    void headersPassThroughAndTheBodyIsPlainText() throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("List-Unsubscribe", "<https://seekfolio.test/api/alerts/unsubscribe?t=abc>");
        headers.put("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");

        mailer.send(mail(TO, "Your sign-in link", headers));

        MimeMessage sent = sender.sent.get(0);
        sent.saveChanges();
        assertThat(sent.getHeader("List-Unsubscribe", null)).isEqualTo("<https://seekfolio.test/api/alerts/unsubscribe?t=abc>");
        assertThat(sent.getHeader("List-Unsubscribe-Post", null)).isEqualTo("List-Unsubscribe=One-Click");
        assertThat(sent.getFrom()[0].toString()).isEqualTo("no-reply@seekfolio.org");
        assertThat(sent.getAllRecipients()[0].toString()).isEqualTo(TO);
        assertThat(sent.getSubject()).isEqualTo("Your sign-in link");
        assertThat(sent.getContentType()).startsWith("text/plain");
        assertThat(sent.getContent()).isEqualTo(BODY);
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        sent.writeTo(raw);
        assertThat(raw.toString()).doesNotContain("text/html", "multipart");
    }

    @Test
    void anHtmlBodyIsSentAsAnAlternativeWithThePlainTextFirst() throws Exception {
        mailer.send(new Mailer.MailMessage(TO, "Your sign-in link", BODY, Map.of(), "<p>hello</p>"));

        MimeMessage sent = sender.sent.get(0);
        sent.saveChanges();
        assertThat(sent.getContentType()).startsWith("multipart/alternative");
        MimeMultipart parts = (MimeMultipart) sent.getContent();
        assertThat(parts.getCount()).isEqualTo(2);
        assertThat(parts.getBodyPart(0).getContentType()).startsWith("text/plain");
        assertThat(parts.getBodyPart(0).getContent()).isEqualTo(BODY);
        assertThat(parts.getBodyPart(1).getContentType()).startsWith("text/html");
        assertThat(parts.getBodyPart(1).getContent()).isEqualTo("<p>hello</p>");
    }

    @Test
    void anyLineBreakInTheAddressOrSubjectIsRefusedAndNothingIsSent() {
        String[] addresses = {"a@example.com\r\nBcc: victim@example.com", "a@example.com\nBcc: v@example.com",
                "a@example.com\rX: y", "a@example.com\0"};
        for (String bad : addresses) {
            assertThatThrownBy(() -> mailer.send(mail(bad, "Subject", Map.of()))).isInstanceOf(MailFailedException.class);
        }
        for (String bad : new String[] {"Hi\r\nBcc: victim@example.com", "Hi\nX: y", "Hi\rX: y"}) {
            assertThatThrownBy(() -> mailer.send(mail(TO, bad, Map.of()))).isInstanceOf(MailFailedException.class);
        }
        assertThat(sender.sent).isEmpty();
    }

    @Test
    void anythingThatIsNotOneAddressIsRefused() {
        for (String bad : new String[] {"", "no-at-sign", "a@example.com, b@example.com", "Name <a@example.com>"}) {
            assertThatThrownBy(() -> mailer.send(mail(bad, "Subject", Map.of()))).as(bad)
                    .isInstanceOf(MailFailedException.class);
        }
        assertThat(sender.sent).isEmpty();
    }

    @Test
    void lineBreaksOrReservedNamesInAHeaderAreRefused() {
        Map<String, Map<String, String>> bad = Map.of(
                "value with CRLF", Map.of("List-Unsubscribe", "<https://a.test>\r\nBcc: victim@example.com"),
                "value with LF", Map.of("List-Unsubscribe", "x\nBcc: v@example.com"),
                "name with CRLF", Map.of("X-A\r\nBcc", "v@example.com"),
                "name with colon", Map.of("X-A: b", "c"),
                "reserved Bcc", Map.of("Bcc", "v@example.com"),
                "reserved To, any case", Map.of("tO", "v@example.com"),
                "non-ASCII value", Map.of("X-A", "café"));
        bad.forEach((label, headers) -> assertThatThrownBy(() -> mailer.send(mail(TO, "Subject", headers)))
                .as(label).isInstanceOf(MailFailedException.class));
        assertThat(sender.sent).isEmpty();
    }

    @Test
    void aSendFailureCarriesNoAddressBodyOrCause() {
        sender.fail = true;
        assertThatThrownBy(() -> mailer.send(mail(TO, "Secret subject", Map.of())))
                .isInstanceOf(MailFailedException.class)
                .hasNoCause()
                .message().contains("MailSendException").doesNotContain(TO, "CANARY-LINK", "Secret subject", "550");
    }

    @Test
    void aRefusalBeforeSendingNamesNoAddressEither() {
        assertThatThrownBy(() -> mailer.send(mail("canary@example.com\r\nBcc: x@example.com", "Secret subject", Map.of())))
                .isInstanceOf(MailFailedException.class)
                .hasNoCause()
                .message().doesNotContain("canary@example.com", "Bcc", "CANARY-LINK", "Secret subject");
    }

    @Test
    void theSmtpConnectionComesFromTheSettingsAndRequiresStartTls() {
        JavaMailSenderImpl built = MailConfiguration.sender(
                new MailProperties("no-reply@seekfolio.org", "smtp.provider.test", 587, "user", "pw", true));
        assertThat(built.getHost()).isEqualTo("smtp.provider.test");
        assertThat(built.getPort()).isEqualTo(587);
        assertThat(built.getUsername()).isEqualTo("user");
        assertThat(built.getJavaMailProperties()).containsEntry("mail.smtp.auth", "true")
                .containsEntry("mail.smtp.starttls.required", "true")
                .containsEntry("mail.smtp.ssl.checkserveridentity", "true")
                .containsKey("mail.smtp.connectiontimeout")
                .doesNotContainKey("mail.smtp.ssl.enable");
        assertThat(MailConfiguration.sender(new MailProperties("a@b.test", "h", 465, "u", "p", true))
                .getJavaMailProperties()).containsEntry("mail.smtp.ssl.enable", "true");
    }

    @Test
    void thePasswordIsNotPrinted() {
        assertThat(new MailProperties("a@b.test", "h", 587, "user-canary", "pw-canary", true).toString())
                .doesNotContain("pw-canary", "user-canary", "a@b.test");
    }
}
