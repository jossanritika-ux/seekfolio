package design.seekfolio.accounts;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seekfolio.accounts.mail.*}: the SMTP account every email goes through in {@code prod}. Plain SMTP,
 * so any provider (Amazon SES, Resend, Postmark) works by configuration alone; the environment variables
 * are {@code SEEKFOLIO_MAIL_HOST}, {@code _PORT}, {@code _USERNAME}, {@code _PASSWORD}, {@code _FROM} and
 * {@code _STARTTLS}. Development does not send mail ({@link ConsoleMailer}), so nothing here is needed.
 *
 * @param from     the sender address (on a domain with SPF, DKIM and DMARC set up)
 * @param host     the SMTP server
 * @param port     the SMTP port (587 with STARTTLS; 465 means TLS from the first byte)
 * @param username the SMTP login
 * @param password the SMTP password; never logged, and left out of {@link #toString()}
 * @param startTls require STARTTLS (the connection is refused rather than sent in the clear)
 */
@ConfigurationProperties("seekfolio.accounts.mail")
public record MailProperties(String from, String host, int port, String username, String password, boolean startTls) {

    public MailProperties {
        from = from == null ? "" : from.strip();
        host = host == null ? "" : host.strip();
        port = port > 0 ? port : 587;
        username = username == null ? "" : username;
        password = password == null ? "" : password;
    }

    @Override
    public String toString() {
        return "MailProperties[host=" + host + ", port=" + port + ", startTls=" + startTls + "]";
    }
}
