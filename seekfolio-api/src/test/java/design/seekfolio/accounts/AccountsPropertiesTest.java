package design.seekfolio.accounts;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real application.yml and application-prod.yml bind to {@link AccountsProperties}, and the
 * {@code prod} guard refuses each unsafe setting. No database, no web server.
 */
class AccountsPropertiesTest {

    @Configuration
    @EnableConfigurationProperties({AccountsProperties.class, CleanupProperties.class})
    @ComponentScan(basePackages = "design.seekfolio.accounts", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*ProdAccountsGuard"))
    static class Minimal {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Minimal.class);

    private static final String SECRET = "SEEKFOLIO_UNSUBSCRIBE_SECRET=0123456789abcdef0123456789abcdef";

    private final ApplicationContextRunner prod = runner.withPropertyValues("spring.profiles.active=prod");

    @Test
    void theDevelopmentDefaults() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            AccountsProperties accounts = context.getBean(AccountsProperties.class);
            assertThat(accounts.publicBaseUrl()).isEqualTo("http://localhost:8080");
            assertThat(accounts.session().lifetime()).isEqualTo(Duration.ofDays(30));
            assertThat(accounts.session().secureCookie()).isFalse();
            assertThat(SessionCookies.nameFor(accounts.session().secureCookie())).isEqualTo("seekfolio_session");
            assertThat(accounts.links().lifetime()).isEqualTo(Duration.ofMinutes(15));
            assertThat(accounts.links().perAddressPerHour()).isEqualTo(5);
            assertThat(accounts.links().perIpPerHour()).isEqualTo(20);
            assertThat(accounts.devSignInEnabled()).isFalse();
            assertThat(accounts.alerts().maxJobsPerEmail()).isEqualTo(25);
            assertThat(accounts.purgeAfter()).isEqualTo(Duration.ofDays(7));
            // No guard outside prod: plain-http development is allowed.
            assertThat(context).doesNotHaveBean(ProdAccountsGuard.class);
        });
    }

    @Test
    void unsetOrNonsenseValuesFallBackToTheDefaults() {
        AccountsProperties empty = new AccountsProperties(null, null, null, false, null, null);
        assertThat(empty.session().lifetime()).isEqualTo(Duration.ofDays(30));
        assertThat(empty.links().perIpPerHour()).isEqualTo(20);
        assertThat(empty.alerts().maxJobsPerEmail()).isEqualTo(25);
        assertThat(empty.purgeAfter()).isEqualTo(Duration.ofDays(7));
        assertThat(new AccountsProperties(null, null, null, false, null, Duration.ofDays(-2)).purgeAfter()).isEqualTo(Duration.ofDays(7));
        assertThat(new AccountsProperties.Session(Duration.ofDays(-1), true).lifetime()).isEqualTo(Duration.ofDays(30));
        assertThat(new AccountsProperties.LoginLinks(Duration.ZERO, -3, 0).perAddressPerHour()).isEqualTo(5);
    }

    @Test
    void cleanupDefaultsToOnWithASevenDayGraceNeverBelowTheSendLimitWindow() {
        assertThat(new CleanupProperties(true, null).requestRetention()).isEqualTo(Duration.ofDays(30));
        assertThat(new CleanupProperties(true, null, Duration.ofDays(-1)).requestRetention()).isEqualTo(Duration.ofDays(30));
        assertThat(new CleanupProperties(true, null).tokenGrace()).isEqualTo(Duration.ofDays(7));
        assertThat(new CleanupProperties(true, Duration.ofDays(-1)).tokenGrace()).isEqualTo(Duration.ofDays(7));
        assertThat(new CleanupProperties(true, Duration.ZERO).tokenGrace()).isEqualTo(LoginTokenService.WINDOW);
        assertThat(new CleanupProperties(true, Duration.ofDays(2)).tokenGrace()).isEqualTo(Duration.ofDays(2));
        runner.run(context -> {
            CleanupProperties cleanup = context.getBean(CleanupProperties.class);
            assertThat(cleanup.enabled()).isTrue();
            assertThat(cleanup.tokenGrace()).isEqualTo(Duration.ofDays(7));
        });
    }

    @Test
    void prodBindsTheSafeValuesWhenTheBaseUrlIsSet() {
        prod.withPropertyValues("SEEKFOLIO_PUBLIC_BASE_URL=https://seekfolio.org", SECRET).run(context -> {
            assertThat(context).hasNotFailed();
            AccountsProperties accounts = context.getBean(AccountsProperties.class);
            assertThat(accounts.publicBaseUrl()).isEqualTo("https://seekfolio.org");
            assertThat(accounts.session().secureCookie()).isTrue();
            assertThat(SessionCookies.nameFor(accounts.session().secureCookie())).isEqualTo("__Host-session");
            assertThat(accounts.devSignInEnabled()).isFalse();
            assertThat(accounts.alerts().unsubscribeSecret()).hasSize(32);
        });
    }

    @Test
    void prodRefusesAMissingOrShortUnsubscribeSecretNamingTheVariableNeverTheValue() {
        prod.withPropertyValues("SEEKFOLIO_PUBLIC_BASE_URL=https://seekfolio.org").run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("SEEKFOLIO_UNSUBSCRIBE_SECRET");
        });
        prod.withPropertyValues("SEEKFOLIO_PUBLIC_BASE_URL=https://seekfolio.org",
                "SEEKFOLIO_UNSUBSCRIBE_SECRET=short-secret-value").run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("SEEKFOLIO_UNSUBSCRIBE_SECRET")
                    .doesNotContain("short-secret-value");
        });
    }

    @Test
    void theSecretIsNotPrintedByToString() {
        AccountsProperties.Alerts alerts = new AccountsProperties.Alerts(25, "super-secret-signing-key-0123456789");

        assertThat(alerts.toString()).doesNotContain("super-secret");
        assertThat(new AccountsProperties(null, null, null, false, alerts, null).toString()).doesNotContain("super-secret");
    }

    @Test
    void prodRefusesAnUnsetBaseUrlNamingTheVariable() {
        prod.run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("SEEKFOLIO_PUBLIC_BASE_URL");
        });
    }

    @Test
    void prodRefusesABaseUrlThatIsNotHttps() {
        for (String bad : new String[] {"http://secret-host.test", "https://secret-host.test/app", "secret-host.test", "https://u:p@secret-host.test"}) {
            prod.withPropertyValues("SEEKFOLIO_PUBLIC_BASE_URL=" + bad).run(context -> {
                assertThat(context).as(bad).hasFailed();
                assertThat(rootMessage(context.getStartupFailure())).as(bad)
                        .contains("SEEKFOLIO_PUBLIC_BASE_URL").doesNotContain(bad);
            });
        }
    }

    @Test
    void prodRefusesAnInsecureSessionCookie() {
        prod.withPropertyValues("SEEKFOLIO_PUBLIC_BASE_URL=https://seekfolio.org",
                "seekfolio.accounts.session.secure-cookie=false").run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("secure-cookie");
        });
    }

    @Test
    void prodRefusesDeveloperSignIn() {
        prod.withPropertyValues("SEEKFOLIO_PUBLIC_BASE_URL=https://seekfolio.org",
                "seekfolio.accounts.dev-sign-in-enabled=true").run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("dev-sign-in-enabled");
        });
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return String.valueOf(t.getMessage());
    }
}
