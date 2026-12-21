package design.seekfolio.shared;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ClientAddressTest {

    private static MockHttpServletRequest request(String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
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
}
