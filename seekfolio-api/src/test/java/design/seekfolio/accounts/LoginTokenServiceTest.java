package design.seekfolio.accounts;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class LoginTokenServiceTest {

    private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]{43})");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T10:00:00Z"));
    private final FakeUserRepository repository = new FakeUserRepository();
    private final List<Mailer.MailMessage> sent = new ArrayList<>();
    private LoginTokenService service;

    @BeforeEach
    void setUp() {
        AccountsProperties properties = new AccountsProperties("https://seekfolio.test",
                new AccountsProperties.Session(null, false),
                new AccountsProperties.LoginLinks(Duration.ofMinutes(15), 5, 20), false, null, null);
        service = new LoginTokenService(repository, sent::add, properties, clock);
    }

    private String tokenOf(Mailer.MailMessage message) {
        Matcher matcher = TOKEN.matcher(message.textBody());
        assertThat(matcher.find()).as("the mail carries a link").isTrue();
        return matcher.group(1);
    }

    @Test
    void aRequestedLinkSignsTheAddressInOnceAndCreatesTheUser() {
        service.request("ann@example.com", "10.0.0.1");

        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).to()).isEqualTo("ann@example.com");
        assertThat(sent.get(0).textBody()).contains("https://seekfolio.test/api/auth/email/verify?token=");
        String link = sent.get(0).textBody().lines().filter(line -> line.startsWith("https://")).findFirst().orElseThrow();
        assertThat(sent.get(0).htmlBody()).contains("href=\"" + link + "\"", "https://seekfolio.test/assets/email-logo.png")
                .doesNotContain("{{");
        String token = tokenOf(sent.get(0));

        Optional<UserId> first = service.consume(token);
        assertThat(first).isPresent();
        assertThat(service.consume(token)).as("a second use").isEmpty();
    }

    @Test
    void twoLinksForOneAddressSignInTheSameUser() {
        service.request("ann@example.com", "10.0.0.1");
        service.request("ann@example.com", "10.0.0.1");

        UserId one = service.consume(tokenOf(sent.get(0))).orElseThrow();
        UserId two = service.consume(tokenOf(sent.get(1))).orElseThrow();
        assertThat(one).isEqualTo(two);
    }

    @Test
    void aTokenStopsWorkingAfterTheConfiguredLifetime() {
        service.request("ann@example.com", "10.0.0.1");
        String token = tokenOf(sent.get(0));

        clock.advance(Duration.ofMinutes(15));

        assertThat(service.consume(token)).isEmpty();
    }

    @Test
    void aTokenStillWorksJustBeforeItExpires() {
        service.request("ann@example.com", "10.0.0.1");
        String token = tokenOf(sent.get(0));

        clock.advance(Duration.ofMinutes(15).minusSeconds(1));

        assertThat(service.consume(token)).isPresent();
    }

    @Test
    void theSixthRequestForOneAddressInAnHourSendsNothingAndStillReturnsNormally() {
        for (int i = 0; i < 5; i++) {
            service.request("ann@example.com", "10.0.0." + i);
        }
        assertThat(sent).hasSize(5);

        assertThatCode(() -> service.request("ann@example.com", "10.0.0.9")).doesNotThrowAnyException();

        assertThat(sent).hasSize(5);
        assertThat(repository.tokenCount()).isEqualTo(5);
    }

    @Test
    void theAddressLimitOpensAgainAfterTheHour() {
        for (int i = 0; i < 5; i++) {
            service.request("ann@example.com", "10.0.0.1");
        }
        clock.advance(Duration.ofMinutes(61));

        service.request("ann@example.com", "10.0.0.1");

        assertThat(sent).hasSize(6);
    }

    @Test
    void theTwentyFirstRequestFromOneClientInAnHourSendsNothing() {
        for (int i = 0; i < 20; i++) {
            service.request("user" + i + "@example.com", "10.0.0.1");
        }
        assertThat(sent).hasSize(20);

        service.request("another@example.com", "10.0.0.1");

        assertThat(sent).hasSize(20);
        service.request("another@example.com", "10.0.0.2");
        assertThat(sent).as("another client is not affected").hasSize(21);
    }

    @Test
    void aFailingMailerDoesNotChangeWhatTheCallerSees() {
        LoginTokenService failing = new LoginTokenService(repository, message -> {
            throw new IllegalStateException("smtp down");
        }, new AccountsProperties(null, null, new AccountsProperties.LoginLinks(null, 5, 20), false, null, null), clock);

        assertThatCode(() -> failing.request("ann@example.com", "10.0.0.1")).doesNotThrowAnyException();
    }

    @Test
    void aTokenThatCouldNotHaveBeenIssuedIsRefused() {
        assertThat(service.consume(null)).isEmpty();
        assertThat(service.consume("nope")).isEmpty();
        assertThat(service.consume("x".repeat(43))).isEmpty();
    }

    @Test
    void aDeletedAccountCannotSignInWithANewLink() {
        service.request("ann@example.com", "10.0.0.1");
        UserId ann = service.consume(tokenOf(sent.get(0))).orElseThrow();
        repository.markDeleted(ann);

        service.request("ann@example.com", "10.0.0.1");

        assertThat(service.consume(tokenOf(sent.get(1)))).isEmpty();
    }
}
