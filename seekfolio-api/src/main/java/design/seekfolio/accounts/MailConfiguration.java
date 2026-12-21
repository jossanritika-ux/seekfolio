package design.seekfolio.accounts;

import java.util.Properties;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** The SMTP connection for {@link SmtpMailer}, built from {@link MailProperties} (not Spring Boot's mail auto-configuration). */
@Configuration(proxyBeanMethods = false)
@Profile("prod")
class MailConfiguration {

    private static final String TIMEOUT_MILLIS = "10000";

    @Bean
    JavaMailSender javaMailSender(MailProperties mail) {
        return sender(mail);
    }

    static JavaMailSenderImpl sender(MailProperties mail) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(mail.host());
        sender.setPort(mail.port());
        sender.setUsername(mail.username());
        sender.setPassword(mail.password());
        sender.setProtocol("smtp");
        sender.setDefaultEncoding("UTF-8");
        Properties p = sender.getJavaMailProperties();
        p.put("mail.smtp.auth", "true");
        p.put("mail.smtp.connectiontimeout", TIMEOUT_MILLIS);
        p.put("mail.smtp.timeout", TIMEOUT_MILLIS);
        p.put("mail.smtp.writetimeout", TIMEOUT_MILLIS);
        p.put("mail.smtp.ssl.checkserveridentity", "true");
        if (mail.port() == 465) {
            p.put("mail.smtp.ssl.enable", "true");
        } else if (mail.startTls()) {
            p.put("mail.smtp.starttls.enable", "true");
            p.put("mail.smtp.starttls.required", "true");
        }
        return sender;
    }
}
