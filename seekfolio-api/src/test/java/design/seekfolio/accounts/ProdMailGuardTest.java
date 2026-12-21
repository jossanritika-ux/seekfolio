package design.seekfolio.accounts;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real application.yml and application-prod.yml bind to {@link MailProperties}; {@code prod} refuses
 * to start without each required setting and wires {@link SmtpMailer}, development wires neither.
 * No database, no web server, no SMTP connection.
 */
class ProdMailGuardTest {

    @Configuration
    @EnableConfigurationProperties(MailProperties.class)
    @ComponentScan(basePackages = "design.seekfolio.accounts", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = ".*(ProdMailGuard|SmtpMailer|MailConfiguration)"))
    static class Minimal {
    }

    private static final String[] COMPLETE = {"SEEKFOLIO_MAIL_HOST=smtp.provider.test",
            "SEEKFOLIO_MAIL_USERNAME=user-canary", "SEEKFOLIO_MAIL_PASSWORD=pw-canary",
            "SEEKFOLIO_MAIL_FROM=no-reply@seekfolio.org"};

    private final ApplicationContextRunner dev = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Minimal.class);

    private final ApplicationContextRunner prod = dev.withPropertyValues("spring.profiles.active=prod");

    @Test
    void developmentNeedsNoMailSettingsAndHasNoSmtpMailer() {
        dev.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(SmtpMailer.class).doesNotHaveBean(ProdMailGuard.class)
                    .doesNotHaveBean(JavaMailSender.class);
            assertThat(context.getBean(MailProperties.class).port()).isEqualTo(587);
            assertThat(context.getBean(MailProperties.class).startTls()).isTrue();
        });
    }

    @Test
    void prodWithEverythingSetUsesTheSmtpMailer() {
        prod.withPropertyValues(COMPLETE).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SmtpMailer.class).hasSingleBean(JavaMailSender.class);
            MailProperties mail = context.getBean(MailProperties.class);
            assertThat(mail.host()).isEqualTo("smtp.provider.test");
            assertThat(mail.port()).isEqualTo(587);
            assertThat(mail.startTls()).isTrue();
            assertThat(mail.from()).isEqualTo("no-reply@seekfolio.org");
        });
    }

    @Test
    void prodRefusesEachMissingSettingNamingTheVariable() {
        for (String variable : new String[] {"HOST", "USERNAME", "PASSWORD", "FROM"}) {
            String name = "SEEKFOLIO_MAIL_" + variable;
            String[] without = java.util.Arrays.stream(COMPLETE).filter(s -> !s.startsWith(name + "=")).toArray(String[]::new);
            prod.withPropertyValues(without).run(context -> {
                assertThat(context).as(name).hasFailed();
                assertThat(rootMessage(context.getStartupFailure())).as(name).contains(name)
                        .doesNotContain("pw-canary", "user-canary");
            });
        }
    }

    @Test
    void prodRefusesBlankSettingsAndANonAddressFrom() {
        prod.withPropertyValues("SEEKFOLIO_MAIL_HOST=  ", "SEEKFOLIO_MAIL_USERNAME=u", "SEEKFOLIO_MAIL_PASSWORD=p",
                "SEEKFOLIO_MAIL_FROM=no-reply@seekfolio.org").run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("SEEKFOLIO_MAIL_HOST");
        });
        for (String bad : new String[] {"plain-text", "a@b.test, c@d.test", "Seek <a@b.test>", "a@b.test\r\nBcc: x@y.test"}) {
            prod.withPropertyValues("SEEKFOLIO_MAIL_HOST=h", "SEEKFOLIO_MAIL_USERNAME=u", "SEEKFOLIO_MAIL_PASSWORD=p",
                    "SEEKFOLIO_MAIL_FROM=" + bad).run(context -> {
                assertThat(context).as(bad).hasFailed();
                assertThat(rootMessage(context.getStartupFailure())).as(bad).contains("SEEKFOLIO_MAIL_FROM")
                        .doesNotContain(bad);
            });
        }
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return String.valueOf(t.getMessage());
    }
}
