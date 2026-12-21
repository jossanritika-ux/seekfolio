package design.seekfolio.accounts;

import jakarta.mail.internet.AddressException;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * In the {@code prod} profile the mail settings must be complete: host, from-address and credentials
 * (the placeholders in application-prod.yml resolve to empty when the variable is unset). Anything
 * missing stops the start-up, naming the variable and never a value. Without them, sign-in links
 * could not be delivered and the failure would only show when the first user asked for one.
 */
@Component
@Profile("prod")
class ProdMailGuard {

    ProdMailGuard(MailProperties mail) {
        require(mail.host(), "SEEKFOLIO_MAIL_HOST");
        require(mail.username(), "SEEKFOLIO_MAIL_USERNAME");
        require(mail.password(), "SEEKFOLIO_MAIL_PASSWORD");
        require(mail.from(), "SEEKFOLIO_MAIL_FROM");
        try {
            SmtpMailer.plainAddress(mail.from());
        } catch (AddressException | IllegalArgumentException e) {
            throw new IllegalStateException("SEEKFOLIO_MAIL_FROM must be one plain email address "
                    + "(for example no-reply@seekfolio.org) when the prod profile is active");
        }
    }

    private static void require(String value, String variable) {
        if (value.isBlank()) {
            throw new IllegalStateException(variable + " must be set when the prod profile is active");
        }
    }
}
