package design.seekfolio.accounts;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * The development mailer: nothing leaves the computer. The log says a message was sent and to nobody
 * in particular; only with the {@code dev} profile active does it also print the body, which is how a
 * developer finds the sign-in link. Never in {@code prod} (or with no profile at all): a link is a
 * credential and logs are kept. In {@code prod} this bean is not created at all: {@link SmtpMailer} is the mailer.
 */
@Component
@Profile("!prod")
@ConditionalOnWebApplication
class ConsoleMailer implements Mailer {

    private static final Logger LOG = LoggerFactory.getLogger(ConsoleMailer.class);

    private final boolean showBody;

    ConsoleMailer(Environment environment) {
        this.showBody = environment.acceptsProfiles(Profiles.of("dev & !prod"));
    }

    @Override
    public void send(MailMessage message) {
        if (showBody) {
            LOG.info("mail sent (development console): {}", message.textBody());
        } else {
            LOG.info("mail sent (console mailer, body not shown)");
        }
    }
}
