package design.seekfolio.accounts;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TokenHasherTest {

    @Test
    void tokensAreFortyThreeUrlSafeCharactersAndNeverRepeat() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 500; i++) {
            String token = TokenHasher.newToken();
            assertThat(token).matches("[A-Za-z0-9_-]{43}");
            assertThat(TokenHasher.looksLikeToken(token)).isTrue();
            assertThat(seen.add(token)).isTrue();
        }
    }

    @Test
    void differentTokensHaveDifferentHashesAndTheSameTokenAlwaysTheSame() {
        String a = TokenHasher.newToken();
        String b = TokenHasher.newToken();

        assertThat(TokenHasher.hash(a)).hasSize(32).isEqualTo(TokenHasher.hash(a)).isNotEqualTo(TokenHasher.hash(b));
    }

    @Test
    void aDerivedValueIsNotTheStoredHash() {
        String token = TokenHasher.newToken();

        assertThat(TokenHasher.derive("label", token)).isNotEqualTo(TokenHasher.hash(token));
        assertThat(TokenHasher.derive("label", token)).isNotEqualTo(TokenHasher.derive("other", token));
    }

    @Test
    void constantTimeEqualsComparesContentAndLength() {
        assertThat(TokenHasher.constantTimeEquals(new byte[] {1, 2, 3}, new byte[] {1, 2, 3})).isTrue();
        assertThat(TokenHasher.constantTimeEquals(new byte[] {1, 2, 3}, new byte[] {1, 2, 4})).isFalse();
        assertThat(TokenHasher.constantTimeEquals(new byte[] {1, 2, 3}, new byte[] {1, 2})).isFalse();
    }

    @Test
    void aValueThatCouldNotBeATokenIsRefusedBeforeAnyLookup() {
        assertThat(TokenHasher.looksLikeToken(null)).isFalse();
        assertThat(TokenHasher.looksLikeToken("")).isFalse();
        assertThat(TokenHasher.looksLikeToken("short")).isFalse();
        assertThat(TokenHasher.looksLikeToken("a".repeat(42) + "'")).isFalse();
        assertThat(TokenHasher.looksLikeToken("a".repeat(44))).isFalse();
    }
}
