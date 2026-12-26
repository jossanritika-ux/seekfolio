package design.seekfolio;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The suite's answer must not depend on {@code .env}, which is git-ignored and so is
 * invisible to the commit under test.
 *
 * <p>Spring reads the process environment as a property source, and relaxed binding maps
 * {@code SEEKFOLIO_ACCOUNTS_DEV_SIGN_IN_ENABLED} onto
 * {@code seekfolio.accounts.dev-sign-in-enabled}, outranking {@code application.yml}. A
 * developer who sets that in {@code .env} — reasonable, it is what makes {@code make run}
 * offer the developer sign-in — used to fail {@link design.seekfolio.accounts.AccountsPropertiesTest}
 * and {@code SecurityConfigurationTest} under {@code make verify}, while the same commit
 * passed in a clean clone. {@code SEEKFOLIO_DB_PORT} reaches {@code spring.datasource.url}
 * the same way.
 *
 * <p>The Makefile closes it: {@code check} and {@code verify} do not source {@code .env},
 * and unset every exported {@code SEEKFOLIO_*} and {@code SPRING_*} variable before
 * starting Maven (see {@code SCRUB_ENV} there). This test is the other half — it fails if a
 * test JVM is ever started with one of those variables visible, whatever the route, so the
 * guarantee cannot quietly come back undone.
 *
 * <p>Every setting these variables would bind to has a default in {@code application.yml},
 * and a test that wants a different value sets it as a property (as
 * {@link SeekfolioApiApplicationTest} does with {@code SEEKFOLIO_DB_HOST} and friends), not
 * through the real environment. So no test needs one of these, and seeing one means
 * something leaked.
 */
class TestEnvironmentHygieneTest {

    @Test
    void noConfigurationVariableFromTheRealEnvironmentReachesTheTestJvm() {
        List<String> leaked = System.getenv().keySet().stream()
                .filter(name -> name.startsWith("SEEKFOLIO_") || name.startsWith("SPRING_"))
                .sorted()
                .toList();

        // Names only, never values: SEEKFOLIO_DB_PASSWORD is one of them.
        assertThat(leaked)
                .as("these environment variables bind to application configuration and would "
                        + "override application.yml, making the suite's result depend on a "
                        + "git-ignored .env. Run the tests through `make check` / `make verify`, "
                        + "which unset them (see SCRUB_ENV in the Makefile)")
                .isEmpty();
    }

    @Test
    void theTwoThatHaveActuallyBrokenTheSuite() {
        Map<String, String> environment = System.getenv();

        assertThat(environment.get("SEEKFOLIO_ACCOUNTS_DEV_SIGN_IN_ENABLED"))
                .as("set in a developer's .env for `make run`; it must never reach a test JVM, "
                        + "where it turns on DevSignInController and fails the accounts tests")
                .isNull();
        assertThat(environment.get("SEEKFOLIO_DB_PORT"))
                .as("also set in a developer's .env; it rewrites spring.datasource.url, which "
                        + "ApplicationDefaultsTest and SeekfolioApiApplicationTest pin")
                .isNull();
        assertThat(environment.get("SPRING_PROFILES_ACTIVE"))
                .as("the tests choose their own profiles; an inherited one would silently change "
                        + "which application-*.yml they bind")
                .isNull();
    }
}
