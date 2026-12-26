package design.seekfolio.shared;

import design.seekfolio.security.LogCapture;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ClientAddressTest {

    private static final String HEADER = "X-Seekfolio-Client-Address";
    private static final String SECRET = "CANARY-PROXYSECRET-4f1c";

    private static MockHttpServletRequest request(String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }

    /** A request as the Pages Function sends it: the client address header plus the secret header. */
    private static MockHttpServletRequest proxied(String address, String secret, String forwardedFor) {
        MockHttpServletRequest request = request(forwardedFor);
        if (address != null) {
            request.addHeader(HEADER, address);
        }
        if (secret != null) {
            request.addHeader(ClientAddress.PROXY_SECRET_HEADER, secret);
        }
        return request;
    }

    @Test
    void withoutTheHeaderItIsTheConnectionAddress() {
        assertThat(ClientAddress.of(request(null), true)).isEqualTo("10.0.0.1");
        assertThat(ClientAddress.of(request(null), false)).isEqualTo("10.0.0.1");
    }

    @Test
    void theHeaderIsIgnoredUnlessTrusted() {
        assertThat(ClientAddress.of(request("198.51.100.7"), false)).isEqualTo("10.0.0.1");
    }

    @Test
    void whenTrustedOnlyTheLastHopCounts() {
        assertThat(ClientAddress.of(request("203.0.113.9, 198.51.100.7"), true)).isEqualTo("198.51.100.7");
        assertThat(ClientAddress.of(request("spoofed, 2001:db8::1"), true)).isEqualTo("2001:db8::1");
    }

    @Test
    void aBlankOrGarbageLastHopFallsBackToTheConnectionAddress() {
        assertThat(ClientAddress.of(request("   "), true)).isEqualTo("10.0.0.1");
        assertThat(ClientAddress.of(request("198.51.100.7, "), true)).isEqualTo("10.0.0.1");
        assertThat(ClientAddress.of(request("198.51.100.7, not an address"), true)).isEqualTo("10.0.0.1");
        assertThat(ClientAddress.of(request("198.51.100.7, <script>"), true)).isEqualTo("10.0.0.1");
        assertThat(ClientAddress.of(request("1".repeat(200)), true)).isEqualTo("10.0.0.1");
    }

    // ---- the secret-guarded client address header ---------------------------------------------

    @Test
    void theGuardedHeaderIsUsedWhenTheSecretMatches() {
        // Both proxies have added their hop to X-Forwarded-For; the guarded header carries the real client.
        assertThat(ClientAddress.of(proxied("203.0.113.9", SECRET, "198.51.100.7"), true, HEADER, SECRET))
                .isEqualTo("203.0.113.9");
        assertThat(ClientAddress.of(proxied("2001:db8::1", SECRET, null), false, HEADER, SECRET))
                .isEqualTo("2001:db8::1");
    }

    @Test
    void aWrongSecretIgnoresTheHeaderAndTheUsualChainApplies() {
        assertThat(ClientAddress.of(proxied("203.0.113.9", "wrong", "198.51.100.7"), true, HEADER, SECRET))
                .isEqualTo("198.51.100.7");
        assertThat(ClientAddress.of(proxied("203.0.113.9", SECRET + "x", null), false, HEADER, SECRET))
                .isEqualTo("10.0.0.1");
        // A prefix of the secret is no more acceptable than an unrelated string.
        assertThat(ClientAddress.of(proxied("203.0.113.9", SECRET.substring(0, 6), null), false, HEADER, SECRET))
                .isEqualTo("10.0.0.1");
    }

    @Test
    void withoutTheSecretHeaderTheGuardedHeaderIsIgnored() {
        assertThat(ClientAddress.of(proxied("203.0.113.9", null, "198.51.100.7"), true, HEADER, SECRET))
                .isEqualTo("198.51.100.7");
        assertThat(ClientAddress.of(proxied("203.0.113.9", null, null), false, HEADER, SECRET))
                .isEqualTo("10.0.0.1");
    }

    @Test
    void theFeatureIsOffWhenEitherSettingIsEmpty() {
        for (String[] off : new String[][] {{null, null}, {"", ""}, {HEADER, ""}, {"", SECRET},
                {HEADER, null}, {null, SECRET}, {"   ", SECRET}}) {
            assertThat(ClientAddress.of(proxied("203.0.113.9", SECRET, "198.51.100.7"), true, off[0], off[1]))
                    .as("header=%s secret=%s", off[0], off[1])
                    .isEqualTo("198.51.100.7");
        }
    }

    @Test
    void aGuardedHeaderThatIsNotAnAddressIsRejected() {
        for (String bad : new String[] {"not an address", "<script>", "", "   ", "1".repeat(200)}) {
            assertThat(ClientAddress.of(proxied(bad, SECRET, "198.51.100.7"), true, HEADER, SECRET))
                    .as(bad).isEqualTo("198.51.100.7");
        }
    }

    @Test
    void forwardedForIsUnchangedWhenTheGuardedHeaderIsAbsent() {
        assertThat(ClientAddress.of(proxied(null, SECRET, "203.0.113.9, 198.51.100.7"), true, HEADER, SECRET))
                .isEqualTo("198.51.100.7");
        assertThat(ClientAddress.of(proxied(null, SECRET, "198.51.100.7"), false, HEADER, SECRET))
                .isEqualTo("10.0.0.1");
        assertThat(ClientAddress.of(proxied(null, SECRET, null), true, HEADER, SECRET)).isEqualTo("10.0.0.1");
    }

    @Test
    void theSecretIsNeverLogged() {
        try (LogCapture logs = new LogCapture("design.seekfolio")) {
            ClientAddress.of(proxied("203.0.113.9", SECRET, null), true, HEADER, SECRET);
            ClientAddress.of(proxied("203.0.113.9", "wrong", null), true, HEADER, SECRET);
            ClientAddress.of(proxied("<script>", SECRET, null), true, HEADER, SECRET);
            assertThat(logs.text()).doesNotContain(SECRET);
        }
    }
}
