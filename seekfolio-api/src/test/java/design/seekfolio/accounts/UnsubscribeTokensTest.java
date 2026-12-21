package design.seekfolio.accounts;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The signed token in the unsubscribe link: it names one user, expires, and cannot be forged or altered. */
class UnsubscribeTokensTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef-secret";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T10:00:00Z"));
    private final UnsubscribeTokens tokens = tokens(SECRET, clock);

    private static UnsubscribeTokens tokens(String secret, MutableClock clock) {
        return new UnsubscribeTokens(
                new AccountsProperties(null, null, null, false, new AccountsProperties.Alerts(25, secret), null), clock);
    }

    private static UserId someone() {
        return new UserId(UUID.randomUUID());
    }

    @Test
    void aTokenNamesTheUserItWasMadeFor() {
        UserId user = someone();

        assertThat(tokens.verify(tokens.issue(user))).contains(user);
    }

    @Test
    void aTokenWorksUntilItsLifetimeHasPassed() {
        UserId user = someone();
        String token = tokens.issue(user);

        clock.advance(UnsubscribeTokens.LIFETIME.minusSeconds(1));
        assertThat(tokens.verify(token)).contains(user);
        clock.advance(Duration.ofSeconds(1));
        assertThat(tokens.verify(token)).isEmpty();
    }

    @Test
    void aTokenSignedWithAnotherKeyIsRefused() {
        String forged = tokens("another-key-another-key-another-key-0", clock).issue(someone());

        assertThat(tokens.verify(forged)).isEmpty();
    }

    @Test
    void changingAnyPartOfATokenRefusesIt() {
        String token = tokens.issue(someone());
        int dot = token.indexOf('.');
        String otherUser = tokens.issue(someone());

        assertThat(tokens.verify(otherUser.substring(0, otherUser.indexOf('.')) + token.substring(dot))).isEmpty();
        assertThat(tokens.verify(token.substring(0, dot) + "." + flip(token.substring(dot + 1)))).isEmpty();
        assertThat(tokens.verify(flip(token.substring(0, dot)) + token.substring(dot))).isEmpty();
        assertThat(tokens.verify(token + "A")).isEmpty();
        assertThat(tokens.verify(token.substring(0, token.length() - 1))).isEmpty();
    }

    @Test
    void malformedTokensAreRefusedWithoutAnError() {
        for (String bad : new String[] {null, "", ".", "a.b", "a.b.c", "!!!.???", "A".repeat(500), "x".repeat(121),
                "' OR 1=1 --", "\u0000", "%00.%00"}) {
            assertThat(tokens.verify(bad)).as("%s", bad).isEmpty();
        }
    }

    @Test
    void theSigningKeyIsNotInTheTokenAndANonProdBlankKeyStillSigns() {
        String token = tokens.issue(someone());
        assertThat(token).doesNotContain(SECRET);

        UnsubscribeTokens development = tokens("", clock);
        UserId user = someone();
        assertThat(development.verify(development.issue(user))).contains(user);
        assertThat(tokens.verify(development.issue(user))).isEmpty();
    }

    private static String flip(String text) {
        char first = text.charAt(0);
        return (first == 'A' ? 'B' : 'A') + text.substring(1);
    }
}
