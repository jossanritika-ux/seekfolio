package design.seekfolio.accounts;

import java.util.Map;

import design.seekfolio.security.LogCapture;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class ConsoleMailerTest {

    private static final Mailer.MailMessage MESSAGE = new Mailer.MailMessage("canary-to@example.com", "Subject",
            "open https://seekfolio.test/api/auth/email/verify?token=CANARY-LINK", Map.of());

    private static String logged(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        try (LogCapture logs = new LogCapture("design.seekfolio")) {
            new ConsoleMailer(environment).send(MESSAGE);
            return logs.text();
        }
    }

    @Test
    void inDevelopmentTheLinkIsPrintedSoADeveloperCanFollowIt() {
        assertThat(logged("dev")).contains("CANARY-LINK").doesNotContain("canary-to@example.com");
    }

    @Test
    void withoutTheDevProfileOnlyThatAMailWasSentIsLogged() {
        assertThat(logged()).contains("mail sent").doesNotContain("CANARY-LINK", "canary-to@example.com");
    }

    @Test
    void inProdTheLinkIsNeverLoggedEvenIfDevIsAlsoActive() {
        assertThat(logged("prod")).doesNotContain("CANARY-LINK", "canary-to@example.com");
        assertThat(logged("dev", "prod")).doesNotContain("CANARY-LINK", "canary-to@example.com");
    }

    @Test
    void aMessageThatIsPrintedWholeShowsNoAddressOrBody() {
        assertThat(MESSAGE.toString()).doesNotContain("canary-to@example.com", "CANARY-LINK");
    }
}
