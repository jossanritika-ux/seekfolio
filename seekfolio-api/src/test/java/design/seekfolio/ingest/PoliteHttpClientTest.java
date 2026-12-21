package design.seekfolio.ingest;

import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import design.seekfolio.ingest.adapters.AshbyAdapter;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.util.unit.DataSize;

import static design.seekfolio.ingest.PoliteHttpClient.ResponseKind.DETAIL;
import static design.seekfolio.ingest.PoliteHttpClient.ResponseKind.LIST;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The real client against a local HTTPS stub. Name resolution and the TCP connection are replaced
 * (the resolver answers with a public-looking address and the connector dials the stub on
 * loopback), so the address policy, the allow-list, robots.txt, redirects, limits and back-off all
 * run for real while no request leaves the machine. The clock and the sleeper are fake, so
 * waiting costs nothing and is asserted exactly.
 */
class PoliteHttpClientTest {

    private static final String LEVER = "api.lever.co";
    private static final String ASHBY = "api.ashbyhq.com";
    private static final String PUBLIC_IP = "93.184.216.34";
    private static final String STUB_ADDRESS = "127.0.0.1";
    private static final String UA = "SeekFolio/1.0 (+https://seekfolio.org; contact@seekfolio.org)";

    private WireMockServer stub;
    private final FakeClock clock = new FakeClock();
    private final List<Long> sleeps = new ArrayList<>();
    private final Map<String, InetAddress[]> dns = new HashMap<>();
    private final List<String> resolved = Collections.synchronizedList(new ArrayList<>());
    private final List<InetAddress> connected = Collections.synchronizedList(new ArrayList<>());
    private final List<CountingSocket> sockets = Collections.synchronizedList(new ArrayList<>());
    private double jitter = 0;

    @BeforeEach
    void startStub() throws UnknownHostException {
        // Bound to the one address the connector dials. A wildcard bind lets another process (an IDE's
        // built-in server, say) own 127.0.0.1 on the very same port, and the client would then be
        // answered by that process instead of the stub.
        stub = new WireMockServer(options().httpDisabled(true).bindAddress(STUB_ADDRESS).dynamicHttpsPort());
        stub.start();
        for (String host : List.of(LEVER, ASHBY, "boards-api.greenhouse.io")) {
            dns.put(host, new InetAddress[] {InetAddress.getByName(PUBLIC_IP)});
        }
    }

    @AfterEach
    void stopStub() {
        stub.stop();
    }

    // ---- harness -------------------------------------------------------------------------------

    /** A socket that counts the bytes the client reads from it, so a test can bound what was read. */
    private static final class CountingSocket extends Socket {
        final java.util.concurrent.atomic.AtomicLong bytesRead = new java.util.concurrent.atomic.AtomicLong();

        CountingSocket(InetAddress address, int port) throws java.io.IOException {
            super(address, port);
        }

        @Override
        public java.io.InputStream getInputStream() throws java.io.IOException {
            return new java.io.FilterInputStream(super.getInputStream()) {
                @Override
                public int read() throws java.io.IOException {
                    int b = super.read();
                    if (b >= 0) {
                        bytesRead.incrementAndGet();
                    }
                    return b;
                }

                @Override
                public int read(byte[] buffer, int offset, int length) throws java.io.IOException {
                    int n = super.read(buffer, offset, length);
                    if (n > 0) {
                        bytesRead.addAndGet(n);
                    }
                    return n;
                }
            };
        }
    }

    private static final class FakeClock extends Clock {
        long now = 1_000_000_000L;

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now);
        }

        @Override
        public long millis() {
            return now;
        }
    }

    /** Limits that do not get in the way unless a test sets them. */
    private static final class Limits {
        double rps = 1000;
        int burst = 1000;
        int retries = 3;
        int threshold = 5;
        Duration openFor = Duration.ofMinutes(5);
        int redirects = 3;
        Duration total = Duration.ofSeconds(10);
        DataSize maxList = DataSize.ofMegabytes(32);
        DataSize maxDetail = DataSize.ofMegabytes(2);
        Duration retryAfterCap = Duration.ofSeconds(60);

        IngestProperties.Http build() {
            return new IngestProperties.Http(Duration.ofSeconds(5), total, maxList, maxDetail, 0.5, rps, burst, retries,
                    Duration.ofMillis(500), retryAfterCap, threshold, openFor, redirects, Duration.ofHours(24),
                    Duration.ofHours(1));
        }
    }

    private DefaultPoliteHttpClient client() {
        return client(new Limits());
    }

    private DefaultPoliteHttpClient client(Limits limits) {
        return client(limits, trustAll());
    }

    private DefaultPoliteHttpClient client(Limits limits, SSLContext tls) {
        DefaultPoliteHttpClient.Resolver resolver = host -> {
            resolved.add(host);
            InetAddress[] answer = dns.get(host);
            if (answer == null) {
                throw new UnknownHostException(host);
            }
            return answer;
        };
        DefaultPoliteHttpClient.Connector connector = (address, port, timeout) -> {
            connected.add(address);
            CountingSocket socket = new CountingSocket(InetAddress.getByName(STUB_ADDRESS), stub.httpsPort());
            sockets.add(socket);
            return socket;
        };
        Sleeper sleeper = millis -> {
            sleeps.add(millis);
            clock.now += millis;
        };
        return new DefaultPoliteHttpClient(Set.of(LEVER, ASHBY, "boards-api.greenhouse.io"), limits.build(), clock,
                new DefaultPoliteHttpClient.Wiring(resolver, connector, tls, sleeper, () -> jitter));
    }

    private static SSLContext trustAll() {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[] {new X509ExtendedTrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
                        throws CertificateException {
                }

                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
                }

                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }}, null);
            return context;
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String url(String host, String path) {
        return "https://" + host + path;
    }

    private void ok(String path, String body) {
        stub.stubFor(get(urlEqualTo(path)).willReturn(aResponse().withStatus(200).withBody(body)));
    }

    private void robots(String body) {
        ok("/robots.txt", body);
    }

    private int requestsTo(String path) {
        return stub.findAll(getRequestedFor(urlEqualTo(path))).size();
    }

    private void assertNothingWasSent() {
        assertThat(connected).as("connections attempted").isEmpty();
        assertThat(stub.getAllServeEvents()).as("requests that reached the server").isEmpty();
    }

    @Test
    void theStubCannotBeShadowedByAnotherListenerOnItsPort() throws java.io.IOException {
        // On macOS a listener on 127.0.0.1 can share a port with a wildcard listener, and connections
        // to 127.0.0.1 then go to it. That is how an IDE's server answered the client in place of the stub.
        try (java.net.ServerSocket shadow = new java.net.ServerSocket()) {
            shadow.setReuseAddress(true);
            assertThatThrownBy(() -> shadow.bind(new java.net.InetSocketAddress(InetAddress.getByName(STUB_ADDRESS),
                    stub.httpsPort()))).isInstanceOf(java.net.BindException.class);
        }
    }

    // ---- identity and plain behaviour ----------------------------------------------------------

    @Test
    void sendsIdentifyingUserAgent() {
        ok("/v0/postings/acme", "[]");

        assertThat(client().getBody(url(LEVER, "/v0/postings/acme"), LIST)).isEqualTo("[]");

        stub.verify(getRequestedFor(urlEqualTo("/v0/postings/acme"))
                .withHeader("User-Agent", equalTo(UA))
                .withHeader("Host", equalTo(LEVER))
                .withHeader("Accept-Encoding", equalTo("identity")));
        stub.verify(getRequestedFor(urlEqualTo("/robots.txt")).withHeader("User-Agent", equalTo(UA)));
    }

    @Test
    void postsJsonAndReturnsTheBody() {
        stub.stubFor(post(urlEqualTo("/search")).willReturn(aResponse().withStatus(200).withBody("{\"ok\":1}")));

        assertThat(client().postJson(url(LEVER, "/search"), "{\"q\":\"design\"}", LIST)).isEqualTo("{\"ok\":1}");

        stub.verify(postRequestedFor(urlEqualTo("/search"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withHeader("User-Agent", equalTo(UA))
                .withRequestBody(equalTo("{\"q\":\"design\"}")));
    }

    @Test
    void readsAChunkedBodyAndUtf8() {
        stub.stubFor(get(urlEqualTo("/chunked")).willReturn(aResponse().withStatus(200)
                .withBody("café – design " + "x".repeat(3000)).withChunkedDribbleDelay(5, 5)));

        assertThat(client().getBody(url(LEVER, "/chunked"), LIST)).startsWith("café – design x");
    }

    @Test
    void anErrorStatusIsReportedWithHostAndStatusOnly() {
        stub.stubFor(get(urlEqualTo("/gone")).willReturn(aResponse().withStatus(404).withBody("secret body")));

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/gone?token=SECRET"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                    assertThat(e.host()).isEqualTo(LEVER);
                    assertThat(e.status()).isEqualTo(404);
                    assertThat(e.getMessage()).isEqualTo("api.lever.co answered 404");
                });
        assertThat(requestsTo("/gone?token=SECRET")).isEqualTo(1); // a 404 is final, not retried
    }

    // ---- rate limit, back-off, circuit ---------------------------------------------------------

    @Test
    void respectsPerSourceRateLimit() {
        ok("/a", "a");
        Limits limits = new Limits();
        limits.rps = 2;
        limits.burst = 1;
        DefaultPoliteHttpClient client = client(limits);

        client.getBody(url(LEVER, "/a"), LIST);
        client.getBody(url(LEVER, "/a"), LIST);
        client.getBody(url(LEVER, "/a"), LIST);

        // robots.txt took the first token, then each of the three requests waits half a second.
        assertThat(sleeps).containsExactly(500L, 500L, 500L);

        sleeps.clear();
        clock.now += 10_000; // the bucket refills
        client.getBody(url(LEVER, "/a"), LIST);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void theRateLimitIsPerHostNotGlobal() {
        ok("/a", "a");
        Limits limits = new Limits();
        limits.rps = 1;
        limits.burst = 2;
        DefaultPoliteHttpClient client = client(limits);

        client.getBody(url(LEVER, "/a"), LIST);   // robots + request: both fit the burst of 2
        client.getBody(url(ASHBY, "/a"), LIST);   // another host has its own bucket
        assertThat(sleeps).isEmpty();
    }

    @Test
    void backsOffExponentiallyOn429() {
        stub.stubFor(get(urlEqualTo("/busy")).inScenario("busy").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429)).willSetStateTo("second"));
        stub.stubFor(get(urlEqualTo("/busy")).inScenario("busy").whenScenarioStateIs("second")
                .willReturn(aResponse().withStatus(503)).willSetStateTo("third"));
        stub.stubFor(get(urlEqualTo("/busy")).inScenario("busy").whenScenarioStateIs("third")
                .willReturn(aResponse().withStatus(200).withBody("finally")));

        assertThat(client().getBody(url(LEVER, "/busy"), LIST)).isEqualTo("finally");

        assertThat(sleeps).containsExactly(500L, 1000L);
        assertThat(requestsTo("/busy")).isEqualTo(3);
    }

    @Test
    void backoffAddsJitter() {
        jitter = 1.0; // the top of the range: half the delay again
        stub.stubFor(get(urlEqualTo("/busy")).inScenario("j").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(500)).willSetStateTo("ok"));
        stub.stubFor(get(urlEqualTo("/busy")).inScenario("j").whenScenarioStateIs("ok")
                .willReturn(aResponse().withStatus(200).withBody("x")));

        client().getBody(url(LEVER, "/busy"), LIST);

        assertThat(sleeps).containsExactly(750L);
    }

    @Test
    void honoursRetryAfterButCapsIt() {
        stub.stubFor(get(urlEqualTo("/slow")).inScenario("ra").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3")).willSetStateTo("two"));
        stub.stubFor(get(urlEqualTo("/slow")).inScenario("ra").whenScenarioStateIs("two")
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "86400")).willSetStateTo("three"));
        stub.stubFor(get(urlEqualTo("/slow")).inScenario("ra").whenScenarioStateIs("three")
                .willReturn(aResponse().withStatus(200).withBody("done")));

        assertThat(client().getBody(url(LEVER, "/slow"), LIST)).isEqualTo("done");

        assertThat(sleeps).containsExactly(3000L, 60_000L);
    }

    @Test
    void givesUpAfterTheConfiguredRetries() {
        stub.stubFor(get(urlEqualTo("/down")).willReturn(aResponse().withStatus(503)));
        Limits limits = new Limits();
        limits.retries = 2;

        assertThatThrownBy(() -> client(limits).getBody(url(LEVER, "/down"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.status()).isEqualTo(503));

        assertThat(requestsTo("/down")).isEqualTo(3);
        assertThat(sleeps).containsExactly(500L, 1000L);
    }

    @Test
    void opensCircuitAfterRepeatedFailures() {
        stub.stubFor(get(urlEqualTo("/flaky")).willReturn(aResponse().withStatus(500)));
        Limits limits = new Limits();
        limits.retries = 0;
        limits.threshold = 3;
        DefaultPoliteHttpClient client = client(limits);

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> client.getBody(url(LEVER, "/flaky"), LIST))
                    .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.status()).isEqualTo(500));
        }
        int before = stub.getAllServeEvents().size();

        assertThatThrownBy(() -> client.getBody(url(LEVER, "/flaky"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                    assertThat(e.status()).isZero();
                    assertThat(e.getMessage()).isEqualTo("api.lever.co is suspended after repeated failures");
                });
        assertThat(stub.getAllServeEvents()).as("no request while open").hasSize(before);

        // Another host is unaffected.
        ok("/fine", "fine");
        assertThat(client.getBody(url(ASHBY, "/fine"), LIST)).isEqualTo("fine");
    }

    @Test
    void theCircuitTestsTheHostAfterTheCoolDownAndClosesOnSuccess() {
        stub.stubFor(get(urlEqualTo("/flaky")).inScenario("c").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(500)));
        Limits limits = new Limits();
        limits.retries = 0;
        limits.threshold = 2;
        DefaultPoliteHttpClient client = client(limits);
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> client.getBody(url(LEVER, "/flaky"), LIST)).isInstanceOf(SourceUnavailableException.class);
        }
        stub.resetAll();
        ok("/flaky", "back");

        clock.now += Duration.ofMinutes(5).toMillis();

        assertThat(client.getBody(url(LEVER, "/flaky"), LIST)).isEqualTo("back");
        assertThat(client.getBody(url(LEVER, "/flaky"), LIST)).isEqualTo("back"); // closed again
    }

    @Test
    void aFailedTrialReopensTheCircuitForAnotherCoolDown() {
        stub.stubFor(get(urlEqualTo("/flaky")).willReturn(aResponse().withStatus(500)));
        Limits limits = new Limits();
        limits.retries = 0;
        limits.threshold = 2;
        DefaultPoliteHttpClient client = client(limits);
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> client.getBody(url(LEVER, "/flaky"), LIST)).isInstanceOf(SourceUnavailableException.class);
        }
        clock.now += Duration.ofMinutes(5).toMillis();
        assertThatThrownBy(() -> client.getBody(url(LEVER, "/flaky"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.status()).isEqualTo(500));
        int sent = stub.getAllServeEvents().size();

        assertThatThrownBy(() -> client.getBody(url(LEVER, "/flaky"), LIST))
                .hasMessageContaining("suspended");
        assertThat(stub.getAllServeEvents()).hasSize(sent);
    }

    @Test
    void aNotFoundDoesNotCountAgainstTheCircuit() {
        Limits limits = new Limits();
        limits.retries = 0;
        limits.threshold = 2;
        DefaultPoliteHttpClient client = client(limits);
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> client.getBody(url(LEVER, "/missing"), LIST))
                    .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.status()).isEqualTo(404));
        }
        ok("/here", "here");
        assertThat(client.getBody(url(LEVER, "/here"), LIST)).isEqualTo("here");
    }

    @Test
    void aConnectionFailureCountsAsNoAnswer() {
        ok("/x", "x");
        boolean[] down = {false};
        DefaultPoliteHttpClient.Connector flaky = (address, port, timeout) -> {
            if (down[0]) {
                throw new java.io.IOException("connection refused to " + address);
            }
            return new Socket(InetAddress.getLoopbackAddress(), stub.httpsPort());
        };
        DefaultPoliteHttpClient client = new DefaultPoliteHttpClient(Set.of(LEVER), new Limits().build(), clock,
                new DefaultPoliteHttpClient.Wiring(host -> new InetAddress[] {InetAddress.getByName(PUBLIC_IP)}, flaky,
                        trustAll(), millis -> clock.now += millis, () -> 0));
        client.getBody(url(LEVER, "/x"), LIST); // robots.txt is now cached
        down[0] = true;

        assertThatThrownBy(() -> client.getBody(url(LEVER, "/x?key=SECRET"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                    assertThat(e.getMessage()).isEqualTo("api.lever.co did not answer");
                    assertThat(e).hasNoCause();
                });
    }

    @Test
    void aServerThatSendsGarbageIsUnreadable() {
        stub.stubFor(get(urlEqualTo("/junk")).willReturn(aResponse().withFault(Fault.RANDOM_DATA_THEN_CLOSE)));

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/junk"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.status()).isZero());
    }

    @Test
    void aCertificateTheJvmDoesNotTrustIsNotAccepted() throws Exception {
        ok("/x", "x");

        // The handshake fails for robots.txt too, and a host whose robots.txt cannot be read is
        // treated as disallowed, so the request itself is never even attempted.
        assertThatThrownBy(() -> client(new Limits(), SSLContext.getDefault()).getBody(url(LEVER, "/x"), LIST))
                .isInstanceOf(SourceUnavailableException.class);
        assertThat(stub.getAllServeEvents()).isEmpty();
    }

    // ---- robots.txt ----------------------------------------------------------------------------

    @Test
    void refusesPathDisallowedByRobotsTxt() {
        robots("User-agent: *\nDisallow: /private\n");
        ok("/private/jobs", "nope");
        ok("/public/jobs", "yes");
        DefaultPoliteHttpClient client = client();

        assertThat(client.getBody(url(LEVER, "/public/jobs"), LIST)).isEqualTo("yes");
        assertThatThrownBy(() -> client.getBody(url(LEVER, "/private/jobs"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                    assertThat(e.status()).isZero();
                    assertThat(e.getMessage()).isEqualTo("api.lever.co was refused by the client");
                });
        assertThat(requestsTo("/private/jobs")).isZero();
    }

    @Test
    void ourOwnRobotsGroupWinsOverTheStarGroup() {
        robots("User-agent: *\nDisallow: /\n\nUser-agent: SeekFolio\nDisallow: /secret\n");
        ok("/open", "open");

        assertThat(client().getBody(url(LEVER, "/open"), LIST)).isEqualTo("open");
    }

    @Test
    void robotsTxtIsCachedForADayThenReadAgain() {
        robots("User-agent: *\nDisallow: /nothing-here\n");
        ok("/a", "a");
        DefaultPoliteHttpClient client = client();

        client.getBody(url(LEVER, "/a"), LIST);
        client.getBody(url(LEVER, "/a"), LIST);
        assertThat(requestsTo("/robots.txt")).isEqualTo(1);

        clock.now += Duration.ofHours(24).toMillis();
        client.getBody(url(LEVER, "/a"), LIST);
        assertThat(requestsTo("/robots.txt")).isEqualTo(2);
    }

    @Test
    void aMissingRobotsTxtAllowsEverything() {
        ok("/a", "a"); // /robots.txt itself is a 404
        assertThat(client().getBody(url(LEVER, "/a"), LIST)).isEqualTo("a");
    }

    @Test
    void aRobotsTxtWeCannotReadDisallowsEverythingForAnHour() {
        stub.stubFor(get(urlEqualTo("/robots.txt")).willReturn(aResponse().withStatus(503)));
        ok("/a", "a");
        Limits limits = new Limits();
        limits.retries = 0;
        DefaultPoliteHttpClient client = client(limits);

        assertThatThrownBy(() -> client.getBody(url(LEVER, "/a"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.status()).isZero());
        assertThat(requestsTo("/a")).isZero();
        assertThatThrownBy(() -> client.getBody(url(LEVER, "/a"), LIST)).isInstanceOf(SourceUnavailableException.class);
        assertThat(requestsTo("/robots.txt")).as("not asked again within the hour").isEqualTo(1);

        stub.resetAll();
        robots("");
        ok("/a", "a");
        clock.now += Duration.ofHours(1).toMillis();
        assertThat(client.getBody(url(LEVER, "/a"), LIST)).isEqualTo("a");
    }

    // ---- allow-list, scheme, SSRF --------------------------------------------------------------

    @Test
    void refusesHostNotOnTheAllowList() {
        assertThatThrownBy(() -> client().getBody(url("evil.example", "/v1/x?api_key=SECRET"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                    assertThat(e.getMessage()).isEqualTo("evil.example was refused by the client");
                    assertThat(e.status()).isZero();
                });

        assertThat(resolved).as("no DNS lookup for a host that is not allowed").isEmpty();
        assertNothingWasSent();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://127.0.0.1/", "https://169.254.169.254/latest/meta-data/", "https://[::1]/", "https://10.0.0.1/",
            "https://localhost/", "https://api.lever.co.evil.example/", "https://evil.example@api.lever.co/",
            "https://api.lever.co:8443/", "https://API.LEVER.CO.:443/x", "https:///x", "https:api.lever.co/x"})
    void refusesAnyTargetOutsideTheAllowListBeforeResolvingIt(String target) {
        assertThatThrownBy(() -> client().getBody(target, LIST)).isInstanceOf(SourceUnavailableException.class);

        assertThat(resolved).isEmpty();
        assertNothingWasSent();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://api.lever.co/v0/postings/x", "HTTP://api.lever.co/x", "ftp://api.lever.co/x", "file:///etc/passwd",
            "//api.lever.co/x", "api.lever.co/x", "", "not a url"})
    void refusesNonHttpsScheme(String target) {
        assertThatThrownBy(() -> client().getBody(target, LIST)).isInstanceOf(SourceUnavailableException.class);

        assertThat(resolved).isEmpty();
        assertNothingWasSent();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "127.0.0.1", "169.254.169.254", "10.0.0.1", "10.255.0.7", "192.168.1.10", "172.16.5.5", "172.31.0.1",
            "100.64.0.1", "0.0.0.0", "::1", "::", "fe80::1", "fd00::1", "::ffff:127.0.0.1", "::ffff:169.254.169.254"})
    void refusesPrivateAndLoopbackAddresses(String address) throws UnknownHostException {
        // An allow-listed name whose DNS answer points inside: refused before any connection.
        dns.put(LEVER, new InetAddress[] {InetAddress.getByName(address)});

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/v0/postings/acme?key=SECRET"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                    assertThat(e.getMessage()).isEqualTo("api.lever.co was refused by the client");
                    assertThat(e.status()).isZero();
                });

        assertNothingWasSent();
    }

    @Test
    void oneBadAddressAmongPublicOnesRefusesTheName() throws UnknownHostException {
        dns.put(LEVER, new InetAddress[] {InetAddress.getByName(PUBLIC_IP), InetAddress.getByName("10.0.0.9")});

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/x"), LIST)).isInstanceOf(SourceUnavailableException.class);

        assertNothingWasSent();
    }

    @Test
    void connectsToTheAddressThatWasCheckedAndResolvesOncePerConnection() throws UnknownHostException {
        ok("/a", "a");
        InetAddress checked = InetAddress.getByName(PUBLIC_IP);

        client().getBody(url(LEVER, "/a"), LIST);

        // robots.txt and the request: two connections, each resolved once and dialled at that answer.
        assertThat(resolved).containsExactly(LEVER, LEVER);
        assertThat(connected).containsExactly(checked, checked);
    }

    @Test
    void anUnknownHostIsNoAnswer() {
        ok("/x", "x");
        DefaultPoliteHttpClient client = client();
        client.getBody(url(LEVER, "/x"), LIST); // robots.txt is now cached
        dns.remove(LEVER);

        assertThatThrownBy(() -> client.getBody(url(LEVER, "/x"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class,
                        e -> assertThat(e.getMessage()).isEqualTo("api.lever.co did not answer"));
    }

    // ---- redirects -----------------------------------------------------------------------------

    @Test
    void followsARedirectOnTheSameHost() {
        stub.stubFor(get(urlEqualTo("/old")).willReturn(aResponse().withStatus(302).withHeader("Location", "/new")));
        ok("/new", "moved");

        assertThat(client().getBody(url(LEVER, "/old"), LIST)).isEqualTo("moved");
    }

    @Test
    void followsARedirectToAnotherAllowListedHostChecksItToo() {
        stub.stubFor(get(urlEqualTo("/old")).willReturn(aResponse().withStatus(301)
                .withHeader("Location", "https://api.ashbyhq.com/posting-api/job-board/x")));
        ok("/posting-api/job-board/x", "board");

        assertThat(client().getBody(url(LEVER, "/old"), LIST)).isEqualTo("board");
        assertThat(resolved).contains(ASHBY);
    }

    @Test
    void refusesRedirectToDisallowedHost() {
        stub.stubFor(get(urlEqualTo("/hop")).willReturn(aResponse().withStatus(302)
                .withHeader("Location", "https://127.0.0.1/admin")));

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/hop"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class,
                        e -> assertThat(e.getMessage()).isEqualTo("127.0.0.1 was refused by the client"));

        assertThat(resolved).as("the loopback address was never looked up").doesNotContain("127.0.0.1");
        assertThat(connected).as("robots.txt and the first request only").hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://169.254.169.254/latest/meta-data/", "https://[::1]/", "https://evil.example/x",
            "https://api.lever.co.evil.example/x", "http://api.lever.co/x", "file:///etc/passwd",
            "https://user@api.lever.co/x"})
    void refusesRedirectsOutOfBounds(String location) {
        stub.stubFor(get(urlEqualTo("/hop")).willReturn(aResponse().withStatus(307).withHeader("Location", location)));

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/hop"), LIST)).isInstanceOf(SourceUnavailableException.class);

        assertThat(connected).as("robots.txt and the first request only").hasSize(2);
        assertThat(requestsTo("/hop")).isEqualTo(1);
        assertThat(resolved).containsOnly(LEVER);
    }

    @Test
    void refusesRedirectToHttp() {
        stub.stubFor(get(urlEqualTo("/hop")).willReturn(aResponse().withStatus(302)
                .withHeader("Location", "http://api.lever.co/plain")));

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/hop"), LIST)).isInstanceOf(SourceUnavailableException.class);

        assertThat(connected).hasSize(2);
    }

    @Test
    void refusesRedirectToAnAllowListedHostThatNowResolvesInside() throws UnknownHostException {
        dns.put(ASHBY, new InetAddress[] {InetAddress.getByName("10.0.0.5")});
        stub.stubFor(get(urlEqualTo("/hop")).willReturn(aResponse().withStatus(302)
                .withHeader("Location", "https://api.ashbyhq.com/x")));

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/hop"), LIST)).isInstanceOf(SourceUnavailableException.class);

        assertThat(connected).as("nothing dialled for the second host").hasSize(2);
        assertThat(requestsTo("/x")).isZero();
    }

    @Test
    void followsAtMostThreeRedirects() {
        for (int i = 0; i < 5; i++) {
            stub.stubFor(get(urlEqualTo("/r" + i)).willReturn(aResponse().withStatus(302)
                    .withHeader("Location", "/r" + (i + 1))));
        }

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/r0"), LIST)).isInstanceOf(SourceUnavailableException.class);

        assertThat(requestsTo("/r0") + requestsTo("/r1") + requestsTo("/r2") + requestsTo("/r3")).isEqualTo(4);
        assertThat(requestsTo("/r4")).isZero();
    }

    @Test
    void aRedirectIntoARobotsDisallowedPathIsRefused() {
        robots("User-agent: *\nDisallow: /private\n");
        stub.stubFor(get(urlEqualTo("/hop")).willReturn(aResponse().withStatus(302).withHeader("Location", "/private/x")));
        ok("/private/x", "no");

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/hop"), LIST)).isInstanceOf(SourceUnavailableException.class);

        assertThat(requestsTo("/private/x")).isZero();
    }

    @Test
    void aRedirectWithoutALocationIsAnError() {
        stub.stubFor(get(urlEqualTo("/hop")).willReturn(aResponse().withStatus(302)));

        assertThatThrownBy(() -> client().getBody(url(LEVER, "/hop"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.status()).isEqualTo(302));
    }

    @Test
    void aPostSurvivesA307ButBecomesAGetAfterA302() {
        stub.stubFor(post(urlEqualTo("/p307")).willReturn(aResponse().withStatus(307).withHeader("Location", "/target")));
        stub.stubFor(post(urlEqualTo("/target")).willReturn(aResponse().withStatus(200).withBody("posted")));
        stub.stubFor(post(urlEqualTo("/p302")).willReturn(aResponse().withStatus(302).withHeader("Location", "/target")));
        ok("/target", "fetched");
        DefaultPoliteHttpClient client = client();

        assertThat(client.postJson(url(LEVER, "/p307"), "{\"a\":1}", LIST)).isEqualTo("posted");
        stub.verify(postRequestedFor(urlEqualTo("/target")).withRequestBody(equalTo("{\"a\":1}")));
        assertThat(client.postJson(url(LEVER, "/p302"), "{\"a\":1}", LIST)).isEqualTo("fetched");
    }

    // ---- limits --------------------------------------------------------------------------------

    @Test
    void abandonsABodyLargerThanTheLimit() {
        stub.stubFor(get(urlEqualTo("/big")).willReturn(aResponse().withStatus(200).withBody("x".repeat(5000))));
        Limits limits = new Limits();
        limits.maxList = DataSize.ofBytes(1000);

        assertThatThrownBy(() -> client(limits).getBody(url(LEVER, "/big"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                    assertThat(e.getMessage()).isEqualTo("api.lever.co sent a body over the size limit");
                    assertThat(e.status()).isZero();
                });
    }

    @Test
    void abandonsAChunkedBodyLargerThanTheLimitWhileReadingIt() {
        stub.stubFor(get(urlEqualTo("/big")).willReturn(aResponse().withStatus(200).withBody("x".repeat(5000))
                .withChunkedDribbleDelay(10, 10)));
        Limits limits = new Limits();
        limits.maxList = DataSize.ofBytes(1000);

        assertThatThrownBy(() -> client(limits).getBody(url(LEVER, "/big"), LIST))
                .hasMessage("api.lever.co sent a body over the size limit");
    }

    /** Everything read from every connection, robots.txt included. */
    private long totalBytesRead() {
        synchronized (sockets) {
            return sockets.stream().mapToLong(socket -> socket.bytesRead.get()).sum();
        }
    }

    @Test
    void aMultiMegabyteBodyIsCutOffLongBeforeItIsRead() {
        int bodySize = 12 * 1024 * 1024;
        stub.stubFor(get(urlEqualTo("/huge")).willReturn(aResponse().withStatus(200).withBody("x".repeat(bodySize))
                .withChunkedDribbleDelay(1200, 1200)));
        Limits limits = new Limits();
        limits.maxList = DataSize.ofKilobytes(100);

        assertThatThrownBy(() -> client(limits).getBody(url(LEVER, "/huge"), LIST))
                .hasMessage("api.lever.co sent a body over the size limit");

        assertThat(totalBytesRead())
                .as("bytes taken off the wire from a %d byte body with a 100 KB cap", bodySize)
                .isLessThan(512 * 1024);
    }

    @Test
    void aBodyThatAnnouncesItsHugeLengthIsRefusedWithoutReadingIt() {
        int bodySize = 12 * 1024 * 1024;
        stub.stubFor(get(urlEqualTo("/huge")).willReturn(aResponse().withStatus(200).withBody("x".repeat(bodySize))));
        Limits limits = new Limits();
        limits.maxList = DataSize.ofKilobytes(100);

        assertThatThrownBy(() -> client(limits).getBody(url(LEVER, "/huge"), LIST))
                .hasMessage("api.lever.co sent a body over the size limit");

        assertThat(totalBytesRead()).isLessThan(512 * 1024);
    }

    @Test
    void aBodyJustUnderTheLimitIsRead() {
        stub.stubFor(get(urlEqualTo("/fit")).willReturn(aResponse().withStatus(200).withBody("x".repeat(1000))));
        Limits limits = new Limits();
        limits.maxList = DataSize.ofBytes(1000);

        assertThat(client(limits).getBody(url(LEVER, "/fit"), LIST)).hasSize(1000);
    }

    // ---- the two response caps -----------------------------------------------------------------

    @Test
    void aListIsHeldToTheListCapAndEverythingElseToTheDetailCap() {
        stub.stubFor(get(urlEqualTo("/body")).willReturn(aResponse().withStatus(200).withBody("x".repeat(5000))));
        Limits limits = new Limits();
        limits.maxList = DataSize.ofBytes(8000);
        limits.maxDetail = DataSize.ofBytes(1000);

        assertThat(client(limits).getBody(url(LEVER, "/body"), LIST)).hasSize(5000);
        assertThatThrownBy(() -> client(limits).getBody(url(LEVER, "/body"), DETAIL))
                .hasMessage("api.lever.co sent a body over the size limit");
    }

    @Test
    void aDetailBodyJustUnderTheDetailCapIsRead() {
        stub.stubFor(get(urlEqualTo("/fit")).willReturn(aResponse().withStatus(200).withBody("x".repeat(1000))));
        Limits limits = new Limits();
        limits.maxDetail = DataSize.ofBytes(1000);

        assertThat(client(limits).getBody(url(LEVER, "/fit"), DETAIL)).hasSize(1000);
    }

    @Test
    void aChunkedDetailBodyOverTheDetailCapIsAbandonedEvenThoughTheListCapWouldAllowIt() {
        stub.stubFor(get(urlEqualTo("/big")).willReturn(aResponse().withStatus(200).withBody("x".repeat(5000))
                .withChunkedDribbleDelay(10, 10)));
        Limits limits = new Limits();
        limits.maxDetail = DataSize.ofBytes(1000);

        assertThatThrownBy(() -> client(limits).getBody(url(LEVER, "/big"), DETAIL))
                .hasMessage("api.lever.co sent a body over the size limit");
        assertThat(client(limits).getBody(url(LEVER, "/big"), LIST)).hasSize(5000);
    }

    @Test
    void aPostIsHeldToTheCapOfItsKind() {
        stub.stubFor(post(urlEqualTo("/search")).willReturn(aResponse().withStatus(200).withBody("x".repeat(5000))));
        Limits limits = new Limits();
        limits.maxDetail = DataSize.ofBytes(1000);

        assertThat(client(limits).postJson(url(LEVER, "/search"), "{}", LIST)).hasSize(5000);
        assertThatThrownBy(() -> client(limits).postJson(url(LEVER, "/search"), "{}", DETAIL))
                .hasMessage("api.lever.co sent a body over the size limit");
    }

    @Test
    void aListOverTheListCapIsRefusedEvenWhenTheDetailCapIsLarger() {
        stub.stubFor(get(urlEqualTo("/big")).willReturn(aResponse().withStatus(200).withBody("x".repeat(5000))));
        Limits limits = new Limits();
        limits.maxList = DataSize.ofBytes(1000);
        limits.maxDetail = DataSize.ofMegabytes(2);

        assertThatThrownBy(() -> client(limits).getBody(url(LEVER, "/big"), LIST))
                .hasMessage("api.lever.co sent a body over the size limit");
    }

    @Test
    void robotsTxtIsHeldToTheDetailCap() {
        robots("User-agent: *\nDisallow: /private/\n#" + "x".repeat(5000));
        ok("/open", "open");
        Limits limits = new Limits();
        limits.maxDetail = DataSize.ofBytes(1000);

        // An unreadable robots.txt means everything is disallowed.
        assertThatThrownBy(() -> client(limits).getBody(url(LEVER, "/open"), LIST))
                .isInstanceOf(SourceUnavailableException.class);
    }

    @Test
    void theReplyCarriesTheNumberOfBytesRead() {
        String body = "café".repeat(100); // 500 bytes, 400 characters
        stub.stubFor(get(urlEqualTo("/sized")).willReturn(aResponse().withStatus(200).withBody(body)));
        stub.stubFor(get(urlEqualTo("/chunked-sized")).willReturn(aResponse().withStatus(200).withBody(body)
                .withChunkedDribbleDelay(5, 5)));

        PoliteHttpClient.Reply fixed = client().get(url(LEVER, "/sized"), LIST);
        PoliteHttpClient.Reply chunked = client().get(url(LEVER, "/chunked-sized"), LIST);

        assertThat(fixed.body()).isEqualTo(body);
        assertThat(fixed.bytes()).isEqualTo(500);
        assertThat(chunked.bytes()).isEqualTo(500);
    }

    /** An Ashby board of {@code megabytes} of full-text postings, only one of which is a design role. */
    private static String ashbyList(int megabytes) {
        String filler = "x".repeat(500_000);
        StringBuilder doc = new StringBuilder("{\"jobs\":[");
        doc.append("{\"id\":\"d1\",\"title\":\"Product Designer\",\"jobUrl\":\"https://jobs.example/d1\","
                + "\"publishedAt\":\"2026-01-01T00:00:00Z\",\"descriptionPlain\":\"small\"}");
        for (int i = 0; doc.length() < megabytes * 1024 * 1024; i++) {
            doc.append(",{\"id\":\"s").append(i).append("\",\"title\":\"Account Executive\",\"jobUrl\":\"https://jobs.example/s")
                    .append(i).append("\",\"publishedAt\":\"2026-01-01T00:00:00Z\",\"descriptionPlain\":\"")
                    .append(filler).append("\"}");
        }
        return doc.append("]}").toString();
    }

    @Test
    void aFifteenMegabyteAshbyListIsReadWholeAndParsedThroughTheAdapter() {
        String doc = ashbyList(15);
        stub.stubFor(get(urlEqualTo("/posting-api/job-board/openai")).willReturn(aResponse().withStatus(200).withBody(doc)));
        Limits limits = new Limits();
        limits.total = Duration.ofSeconds(60);

        BoardResult result = new AshbyAdapter(client(limits), clock).fetch(new Board("ashby", "openai", "OpenAI"),
                id -> java.util.Optional.empty());

        assertThat(doc.length()).isGreaterThan(15 * 1024 * 1024);
        assertThat(result.postings()).extracting(RawPosting::sourceJobId).containsExactly("d1");
        assertThat(result.listBytes()).isEqualTo(doc.length());
    }

    @Test
    void anAshbyListJustOverTheListCapIsRefusedWithoutReadingIt() {
        int bodySize = 32 * 1024 * 1024 + 1;
        stub.stubFor(get(urlEqualTo("/posting-api/job-board/openai")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Length", Integer.toString(bodySize)).withBody("x".repeat(bodySize))));
        Limits limits = new Limits();
        limits.total = Duration.ofSeconds(60);

        assertThatThrownBy(() -> new AshbyAdapter(client(limits), clock).fetch(new Board("ashby", "openai", "OpenAI"),
                id -> java.util.Optional.empty()))
                .isInstanceOfSatisfying(SourceUnavailableException.class,
                        e -> assertThat(e.getMessage()).isEqualTo("api.ashbyhq.com sent a body over the size limit"));

        assertThat(totalBytesRead()).as("an announced length over the cap is refused before the body").isLessThan(512 * 1024);
    }

    @Test
    void aChunkedAshbyListOverTheListCapIsAbandonedBeforeTheEnd() {
        int bodySize = 40 * 1024 * 1024;
        stub.stubFor(get(urlEqualTo("/posting-api/job-board/openai")).willReturn(aResponse().withStatus(200)
                .withBody("x".repeat(bodySize)).withChunkedDribbleDelay(1000, 1000)));
        Limits limits = new Limits();
        limits.total = Duration.ofSeconds(60);

        assertThatThrownBy(() -> new AshbyAdapter(client(limits), clock).fetch(new Board("ashby", "openai", "OpenAI"),
                id -> java.util.Optional.empty()))
                .hasMessage("api.ashbyhq.com sent a body over the size limit");

        assertThat(totalBytesRead()).as("the rest of the body is never read").isLessThan(bodySize);
    }

    @Test
    void givesUpOnAServerThatIsTooSlow() {
        stub.stubFor(get(urlEqualTo("/slow")).willReturn(aResponse().withStatus(200).withBody("late").withFixedDelay(3000)));
        Limits limits = new Limits();
        limits.total = Duration.ofMillis(400);
        limits.retries = 0;

        assertThatThrownBy(() -> client(limits).getBody(url(LEVER, "/slow"), LIST))
                .isInstanceOfSatisfying(SourceUnavailableException.class,
                        e -> assertThat(e.getMessage()).isEqualTo("api.lever.co did not answer"));
    }

    // ---- what is never revealed ----------------------------------------------------------------

    @Test
    void neitherMessagesNorLogsRevealThePathOrTheQuery() {
        Logger logger = (Logger) LoggerFactory.getLogger(DefaultPoliteHttpClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level before = logger.getLevel();
        logger.setLevel(Level.ALL);
        try {
            stub.stubFor(get(urlEqualTo("/secret-board/jobs?api_key=SECRET")).willReturn(aResponse().withStatus(500)));
            Limits limits = new Limits();
            limits.retries = 0;
            limits.threshold = 1;
            DefaultPoliteHttpClient client = client(limits);
            String target = url(LEVER, "/secret-board/jobs?api_key=SECRET");
            List<String> messages = new ArrayList<>();
            for (int i = 0; i < 2; i++) { // a 500, then the open circuit
                try {
                    client.getBody(target, LIST);
                } catch (SourceUnavailableException e) {
                    messages.add(e.getMessage());
                }
            }
            for (String bad : List.of("http://api.lever.co/secret-board?api_key=SECRET", "https://evil.example/secret-board?api_key=SECRET")) {
                try {
                    client.getBody(bad, LIST);
                } catch (SourceUnavailableException e) {
                    messages.add(e.getMessage());
                }
            }

            assertThat(messages).hasSize(4).allSatisfy(m -> assertThat(m).doesNotContain("SECRET", "secret-board", "/"));
            assertThat(appender.list).isNotEmpty().allSatisfy(event ->
                    assertThat(event.getFormattedMessage()).doesNotContain("SECRET", "secret-board", "https://"));
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
    }

    @Test
    void whatTheServerSaysIsNeverLoggedWhetherItIsReadOrRefused() {
        Logger logger = (Logger) LoggerFactory.getLogger(DefaultPoliteHttpClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level before = logger.getLevel();
        logger.setLevel(Level.ALL);
        try {
            stub.stubFor(get(urlEqualTo("/fine")).willReturn(aResponse().withStatus(200)
                    .withBody("{\"email\":\"CANARY-BODY-ok@example.com\"}")));
            stub.stubFor(get(urlEqualTo("/broken")).willReturn(aResponse().withStatus(500)
                    .withBody("CANARY-BODY-error-page")));
            Limits limits = new Limits();
            limits.retries = 0;
            DefaultPoliteHttpClient client = client(limits);

            client.getBody(url(LEVER, "/fine"), LIST);
            assertThatThrownBy(() -> client.getBody(url(LEVER, "/broken"), LIST)).isInstanceOf(SourceUnavailableException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("CANARY"));

            assertThat(appender.list).allSatisfy(event ->
                    assertThat(event.getFormattedMessage()).doesNotContain("CANARY"));
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
    }

    // ---- configuration -------------------------------------------------------------------------

    @Test
    void theAllowListIsDerivedFromTheConfiguredBoards() {
        List<Board> boards = List.of(
                new Board("greenhouse", "figma", "Figma"),
                new Board("greenhouse", "airbnb", "Airbnb"),
                new Board("ashby", "linear", "Linear"),
                new Board("workday", "salesforce", "Salesforce",
                        new Board.Workday("Salesforce.WD12", "salesforce", "External_Career_Site")));

        assertThat(DefaultPoliteHttpClient.allowedHosts(boards, false)).containsExactlyInAnyOrder(
                "boards-api.greenhouse.io", "api.ashbyhq.com", "salesforce.wd12.myworkdayjobs.com");
        assertThat(DefaultPoliteHttpClient.allowedHosts(List.of(), false)).isEmpty();
    }

    @Test
    void hunterIsAllowedOnlyWhenContactsAreEnabled() {
        List<Board> boards = List.of(new Board("lever", "spotify", "Spotify"));

        assertThat(DefaultPoliteHttpClient.allowedHosts(boards, false)).containsExactly("api.lever.co");
        assertThat(DefaultPoliteHttpClient.allowedHosts(boards, true)).containsExactlyInAnyOrder("api.lever.co",
                "api.hunter.io");
    }

    @Test
    void theProductionConstructorBuildsTheAllowListFromTheRegistryOnEveryRequest() {
        MemoryBoardRegistry registry = new MemoryBoardRegistry(List.of(new Board("lever", "spotify", "Spotify")));
        DefaultPoliteHttpClient plain = new DefaultPoliteHttpClient(new IngestProperties(List.of()), registry, clock,
                false);

        // A host outside the list is refused before any lookup, so no network is touched here.
        assertThatThrownBy(() -> plain.getBody("https://api.hunter.io/v2/domain-search?api_key=SECRET", LIST))
                .hasMessage("api.hunter.io was refused by the client");
        assertThatThrownBy(() -> plain.getBody("https://boards-api.greenhouse.io/v1/boards/x/jobs", LIST))
                .hasMessage("boards-api.greenhouse.io was refused by the client");

        // A board taken out of the registry stops being allowed with no restart.
        registry.disable("lever", "spotify");
        assertThatThrownBy(() -> plain.getBody("https://api.lever.co/v0/postings/spotify", LIST))
                .hasMessage("api.lever.co was refused by the client");
    }

    @Test
    void aBoardsLearnedCapHoldsAListBelowTheGlobalLimit() {
        stub.stubFor(get(urlEqualTo("/body")).willReturn(aResponse().withStatus(200).withBody("x".repeat(5000))));
        Limits limits = new Limits();
        limits.maxList = DataSize.ofBytes(8000);

        assertThatThrownBy(() -> ListCap.with(java.util.OptionalLong.of(1000),
                () -> client(limits).getBody(url(LEVER, "/body"), LIST)))
                .hasMessage("api.lever.co sent a body over the size limit");
        assertThat(ListCap.with(java.util.OptionalLong.empty(), () -> client(limits).getBody(url(LEVER, "/body"), LIST)))
                .hasSize(5000);
        assertThat(ListCap.current()).isEmpty();
    }

    @Test
    void aLearnedCapNeverRaisesTheGlobalLimit() {
        stub.stubFor(get(urlEqualTo("/body")).willReturn(aResponse().withStatus(200).withBody("x".repeat(5000))));
        Limits limits = new Limits();
        limits.maxList = DataSize.ofBytes(1000);

        assertThatThrownBy(() -> ListCap.with(java.util.OptionalLong.of(1_000_000),
                () -> client(limits).getBody(url(LEVER, "/body"), LIST)))
                .hasMessage("api.lever.co sent a body over the size limit");
    }

    @Test
    void theRegistryAllowListIsReusedForAWhileAndRebuiltOnATimeoutOrAChange() {
        MemoryBoardRegistry registry = new MemoryBoardRegistry(List.of(new Board("lever", "spotify", "Spotify")));
        DefaultPoliteHttpClient plain = new DefaultPoliteHttpClient(new IngestProperties(List.of()), registry, clock,
                false);
        // Hunter is never in this list, so every call here is refused before any connection is made.
        String refused = "https://api.hunter.io/v2/domain-search";

        assertThatThrownBy(() -> plain.getBody(refused, LIST)).hasMessage("api.hunter.io was refused by the client");
        assertThatThrownBy(() -> plain.getBody(refused, LIST)).hasMessage("api.hunter.io was refused by the client");
        assertThat(registry.schedulableCalls).isEqualTo(1);

        clock.now += DefaultPoliteHttpClient.ALLOW_LIST_TTL_MILLIS;
        assertThatThrownBy(() -> plain.getBody(refused, LIST)).hasMessage("api.hunter.io was refused by the client");
        assertThat(registry.schedulableCalls).isEqualTo(2);

        registry.upsertNew(new Board("greenhouse", "x", "X"), "SEED");
        assertThatThrownBy(() -> plain.getBody(refused, LIST)).hasMessage("api.hunter.io was refused by the client");
        assertThat(registry.schedulableCalls).isEqualTo(3);
    }
}
