package design.seekfolio.accounts;

import java.time.Instant;

import jakarta.servlet.http.Cookie;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Signs a test in without the email flow, for tests of other modules' endpoints that now need a
 * session: it creates the user and the session directly through the application's own beans and
 * returns the cookie to send. Public because those tests live in other packages while
 * {@code SessionService} does not.
 */
public final class TestSessions {

    private TestSessions() {
    }

    /**
     * A session cookie for {@code email} (the user is created when new), named as the application's
     * {@code secure-cookie} setting asks. Works over the real database and over {@link InMemoryAccounts}.
     */
    public static Cookie signedIn(ApplicationContext context, String email) {
        UserRepository users = context.getBean(UserRepository.class);
        SessionService sessions = context.getBean(SessionService.class);
        AccountsProperties properties = context.getBean(AccountsProperties.class);
        UserId user = users.findOrCreateVerifiedUser(email, Instant.now())
                .orElseThrow(() -> new IllegalStateException("the test user could not be created"));
        return new Cookie(SessionCookies.nameFor(properties.session().secureCookie()),
                sessions.create(user, "test").value());
    }

    /**
     * For a test that has no database: accounts kept in memory, so {@link #signedIn} works without one.
     * Use with {@code @Import(TestSessions.InMemoryAccounts.class)}.
     */
    @TestConfiguration
    public static class InMemoryAccounts {

        @Bean
        @Primary
        UserRepository inMemoryUsers() {
            return new FakeUserRepository();
        }
    }
}
