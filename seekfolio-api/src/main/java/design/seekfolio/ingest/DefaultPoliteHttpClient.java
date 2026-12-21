package design.seekfolio.ingest;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The only way the application sends a request to a source. Every guard lives here, so no adapter
 * can skip one:
 *
 * <ul>
 *   <li><strong>https only, allow-listed hosts only.</strong> The allow-list is the hosts of the
 *       configured boards (plus {@code api.hunter.io} when contacts are enabled). Anything else is
 *       refused before any DNS lookup or connection.</li>
 *   <li><strong>Public addresses only, no rebinding.</strong> The host is resolved here, every
 *       address must be public ({@link AddressPolicy}), and the connection goes to the address
 *       that was checked, with the original name for SNI, certificate verification and
 *       {@code Host}. There is no second lookup.</li>
 *   <li><strong>Redirects are followed by hand</strong>, at most {@code maxRedirects}, each hop
 *       through the same checks.</li>
 *   <li><strong>Bounded.</strong> Connect and total timeouts, and a response size limit enforced while
 *       reading. There are two limits and the caller names which applies
 *       ({@link ResponseKind}): the big one only for the list of a board, the small one for
 *       everything else.</li>
 *   <li><strong>Polite.</strong> A token bucket per host, exponential back-off with jitter on
 *       429 and 5xx (honouring a capped {@code Retry-After}), a circuit breaker per host, and
 *       robots.txt per host, cached.</li>
 * </ul>
 *
 * <p>HTTP/1.1 is spoken directly over a TLS socket because {@code java.net.http.HttpClient}
 * cannot be told which address to connect to. A failure is a {@link SourceUnavailableException}
 * whose message holds the host and a status or reason, never the URL: a path may hold a board
 * token and a query string may hold an API key, so nothing here logs either.
 */
@Component
public class DefaultPoliteHttpClient implements PoliteHttpClient {

    /** How the crawler introduces itself, to servers and in robots.txt matching ({@code SeekFolio}). */
    public static final String USER_AGENT = "SeekFolio/1.0 (+https://seekfolio.org; contact@seekfolio.org)";

    private static final Logger LOG = LoggerFactory.getLogger(DefaultPoliteHttpClient.class);
    private static final int HTTPS_PORT = 443;
    private static final int MAX_LINE = 8192;
    private static final int MAX_HEADERS = 100;

    /** DNS. A seam so tests decide what a name resolves to. */
    interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    /** Opens the TCP connection to an address that has already been checked. */
    interface Connector {
        Socket connect(InetAddress address, int port, int timeoutMillis) throws IOException;
    }

    /** The parts of the client that touch the outside world, replaceable in tests. */
    record Wiring(Resolver resolver, Connector connector, SSLContext tls, Sleeper sleeper, DoubleSupplier jitter) {

        static Wiring production() {
            try {
                return new Wiring(InetAddress::getAllByName, DefaultPoliteHttpClient::plainConnect,
                        SSLContext.getDefault(), Sleeper.THREAD, () -> ThreadLocalRandom.current().nextDouble());
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException("no default TLS context", e);
            }
        }
    }

    private record Response(int status, String location, Long retryAfterSeconds, String body, int bytes) {
    }

    /** The server's answer broke the protocol, as opposed to not arriving. */
    private static final class MalformedResponse extends IOException {
        MalformedResponse() {
            super("malformed response");
        }
    }

    private static final class Bucket {
        double tokens;
        long lastMillis;
    }

    private static final class Circuit {
        int failures;
        long openedAtMillis = -1;
        boolean trial;
    }

    private record Robots(RobotsRules rules, long expiresAtMillis) {
    }

    private final Supplier<Set<String>> allowedHosts;
    private final IngestProperties.Http limits;
    private final Clock clock;
    private final Wiring wiring;
    private final int maxListBody;
    private final int maxDetailBody;
    private final Map<String, Bucket> buckets = new HashMap<>();
    private final Map<String, Circuit> circuits = new HashMap<>();
    private final Map<String, Robots> robots = new HashMap<>();

    @Autowired
    public DefaultPoliteHttpClient(IngestProperties properties, BoardRegistry registry, Clock clock,
            @Value("${seekfolio.contacts.enabled:false}") boolean contactsEnabled) {
        this(cached(registry, contactsEnabled, clock), properties.http(), clock, Wiring.production());
    }

    /** How long the allow-list built from the registry is reused before it is read again. */
    static final long ALLOW_LIST_TTL_MILLIS = 30_000;

    /**
     * The allow-list from the registry, reused for {@link #ALLOW_LIST_TTL_MILLIS} and dropped at once when
     * the registry changes, so a board disabled there is still refused immediately.
     */
    private static Supplier<Set<String>> cached(BoardRegistry registry, boolean contactsEnabled, Clock clock) {
        record Entry(Set<String> hosts, long expiresAtMillis) {
        }
        java.util.concurrent.atomic.AtomicReference<Entry> entry = new java.util.concurrent.atomic.AtomicReference<>();
        registry.onChange(() -> entry.set(null));
        return () -> {
            Entry held = entry.get();
            long now = clock.millis();
            if (held != null && now < held.expiresAtMillis()) {
                return held.hosts();
            }
            Set<String> hosts = Set.copyOf(allowedHosts(
                    registry.schedulable().stream().map(BoardState::board).toList(), contactsEnabled));
            entry.set(new Entry(hosts, now + ALLOW_LIST_TTL_MILLIS));
            return hosts;
        };
    }

    DefaultPoliteHttpClient(Set<String> allowedHosts, IngestProperties.Http limits, Clock clock, Wiring wiring) {
        this(constant(allowedHosts), limits, clock, wiring);
    }

    /** The allow-list is asked for on every request; a board disabled in the registry is refused at once. */
    private DefaultPoliteHttpClient(Supplier<Set<String>> allowedHosts, IngestProperties.Http limits, Clock clock,
            Wiring wiring) {
        this.allowedHosts = allowedHosts;
        this.limits = limits;
        this.clock = clock;
        this.wiring = wiring;
        this.maxListBody = capBytes(limits.maxListResponseSize());
        this.maxDetailBody = capBytes(limits.maxDetailResponseSize());
    }

    private static Supplier<Set<String>> constant(Set<String> hosts) {
        Set<String> copy = Set.copyOf(hosts);
        return () -> copy;
    }

    private static int capBytes(org.springframework.util.unit.DataSize size) {
        return (int) Math.min(size.toBytes(), Integer.MAX_VALUE - 8);
    }

    /**
     * The hosts requests may go to: each configured provider's API host and each Workday board's own
     * host, plus Hunter when the contacts feature is switched on.
     */
    static Set<String> allowedHosts(List<Board> boards, boolean contactsEnabled) {
        Set<String> hosts = new TreeSet<>();
        for (Board board : boards) {
            switch (board.provider()) {
                case "greenhouse" -> hosts.add("boards-api.greenhouse.io");
                case "ashby" -> hosts.add("api.ashbyhq.com");
                case "lever" -> hosts.add("api.lever.co");
                case "workday" -> hosts.add((board.workday().host() + ".myworkdayjobs.com").toLowerCase(Locale.ROOT));
                default -> {
                }
            }
        }
        if (contactsEnabled) {
            hosts.add("api.hunter.io");
        }
        return hosts;
    }

    @Override
    public Reply get(String url, ResponseKind kind) {
        return request("GET", url, null, kind);
    }

    @Override
    public Reply post(String url, String jsonBody, ResponseKind kind) {
        return request("POST", url, jsonBody, kind);
    }

    // ---- request flow -------------------------------------------------------------------------

    private Reply request(String method, String url, String body, ResponseKind kind) {
        int cap = kind == ResponseKind.LIST ? (int) Math.min(maxListBody, ListCap.current().orElse(maxListBody))
                : maxDetailBody;
        Response response = follow(method, parse(url), body, true, cap);
        return new Reply(response.body(), response.bytes());
    }

    private Response follow(String firstMethod, URI first, String firstBody, boolean honourRobots, int cap) {
        String method = firstMethod;
        String body = firstBody;
        URI uri = first;
        for (int hop = 0;; hop++) {
            String host = checkTarget(uri);
            if (honourRobots && !robotsFor(host).allows(pathAndQuery(uri))) {
                throw SourceUnavailableException.refused(host);
            }
            Response response = attempts(method, uri, body, host, cap);
            int status = response.status();
            if (status >= 200 && status < 300) {
                return response;
            }
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                if (response.location() == null) {
                    throw new SourceUnavailableException(host, status);
                }
                if (hop >= limits.maxRedirects()) {
                    throw SourceUnavailableException.refused(host);
                }
                uri = redirectTarget(uri, response.location(), host);
                if (status != 307 && status != 308) {
                    method = "GET";
                    body = null;
                }
                continue;
            }
            throw new SourceUnavailableException(host, status);
        }
    }

    /** One logical request: rate limit, circuit, and retries with back-off on 429 and 5xx. */
    private Response attempts(String method, URI uri, String body, String host, int cap) {
        for (int attempt = 0;; attempt++) {
            circuitBeforeAttempt(host);
            Response response;
            try {
                acquireToken(host);
                response = exchange(method, uri, body, host, cap);
            } catch (MalformedResponse e) {
                circuitFailure(host);
                throw SourceUnavailableException.unreadable(host);
            } catch (IOException e) {
                circuitFailure(host);
                throw SourceUnavailableException.noAnswer(host);
            } catch (RuntimeException e) {
                circuitRelease(host); // refused or too large: says nothing about the host's health
                throw e;
            }
            int status = response.status();
            if (status != 429 && status < 500) {
                circuitSuccess(host);
                return response;
            }
            circuitFailure(host);
            if (attempt >= limits.maxRetries()) {
                throw new SourceUnavailableException(host, status);
            }
            pause(host, backoffMillis(attempt, response.retryAfterSeconds()));
        }
    }

    private long backoffMillis(int attempt, Long retryAfterSeconds) {
        long cap = limits.retryAfterCap().toMillis();
        if (retryAfterSeconds != null) {
            return retryAfterSeconds > cap / 1000 ? cap : retryAfterSeconds * 1000;
        }
        long base = limits.backoffBase().toMillis() << Math.min(attempt, 20);
        return Math.min(cap, base + (long) (wiring.jitter().getAsDouble() * base * 0.5));
    }

    private void pause(String host, long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            wiring.sleeper().sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw SourceUnavailableException.noAnswer(host);
        }
    }

    // ---- what a request may be ----------------------------------------------------------------

    private static URI parse(String url) {
        try {
            return new URI(url);
        } catch (URISyntaxException | NullPointerException e) {
            throw SourceUnavailableException.refused("unknown host");
        }
    }

    /** Scheme, authority and host rules; returns the lower-case host. Runs before any DNS or connection. */
    private String checkTarget(URI uri) {
        String host = uri.getHost() == null ? "unknown host" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null
                || uri.getPort() != -1 && uri.getPort() != HTTPS_PORT || !allowedHosts.get().contains(host)) {
            throw SourceUnavailableException.refused(host);
        }
        return host;
    }

    private URI redirectTarget(URI from, String location, String host) {
        try {
            return from.resolve(new URI(location.strip()));
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw SourceUnavailableException.refused(host);
        }
    }

    private static String pathAndQuery(URI uri) {
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery();
    }

    // ---- robots.txt ---------------------------------------------------------------------------

    private RobotsRules robotsFor(String host) {
        long now = clock.millis();
        synchronized (robots) {
            Robots cached = robots.get(host);
            if (cached != null && now < cached.expiresAtMillis()) {
                return cached.rules();
            }
        }
        Robots fresh = fetchRobots(host, now);
        synchronized (robots) {
            robots.put(host, fresh);
        }
        return fresh.rules();
    }

    /**
     * A missing or empty robots.txt allows everything, as does any 4xx other than 429 (RFC 9309).
     * A server error, no answer, or a refusal means we cannot know, so everything is disallowed for
     * the failure TTL.
     */
    private Robots fetchRobots(String host, long now) {
        try {
            Response response = follow("GET", parse("https://" + host + "/robots.txt"), null, false, maxDetailBody);
            return new Robots(RobotsRules.parse(response.body()), now + limits.robotsTtl().toMillis());
        } catch (SourceUnavailableException e) {
            if (e.status() >= 400 && e.status() < 500 && e.status() != 429) {
                return new Robots(RobotsRules.allowAll(), now + limits.robotsTtl().toMillis());
            }
            return new Robots(RobotsRules.disallowAll(), now + limits.robotsFailureTtl().toMillis());
        }
    }

    // ---- rate limit and circuit ---------------------------------------------------------------

    private void acquireToken(String host) {
        long waitMillis;
        double rate = limits.requestsPerSecond();
        synchronized (buckets) {
            long now = clock.millis();
            Bucket bucket = buckets.computeIfAbsent(host, h -> {
                Bucket b = new Bucket();
                b.tokens = limits.burst();
                b.lastMillis = now;
                return b;
            });
            bucket.tokens = Math.min(limits.burst(), bucket.tokens + (now - bucket.lastMillis) * rate / 1000.0);
            bucket.lastMillis = now;
            bucket.tokens -= 1;
            waitMillis = bucket.tokens >= 0 ? 0 : (long) Math.ceil(-bucket.tokens * 1000.0 / rate);
        }
        pause(host, waitMillis);
    }

    private void circuitBeforeAttempt(String host) {
        synchronized (circuits) {
            Circuit circuit = circuits.computeIfAbsent(host, h -> new Circuit());
            if (circuit.openedAtMillis < 0) {
                return;
            }
            boolean cooledDown = clock.millis() - circuit.openedAtMillis >= limits.circuitOpenFor().toMillis();
            if (cooledDown && !circuit.trial) {
                circuit.trial = true; // half-open: this one request tests the host
                return;
            }
        }
        throw SourceUnavailableException.circuitOpen(host);
    }

    private void circuitSuccess(String host) {
        synchronized (circuits) {
            Circuit circuit = circuits.get(host);
            circuit.failures = 0;
            circuit.openedAtMillis = -1;
            circuit.trial = false;
        }
    }

    /** Counts a failed attempt; opens the circuit at the threshold or when the trial request failed. */
    private void circuitFailure(String host) {
        synchronized (circuits) {
            Circuit circuit = circuits.get(host);
            circuit.failures++;
            if (circuit.trial || circuit.failures >= limits.circuitFailureThreshold()) {
                if (circuit.openedAtMillis < 0 || circuit.trial) {
                    LOG.warn("circuit opened for {} after {} consecutive failed attempts", host, circuit.failures);
                }
                circuit.openedAtMillis = clock.millis();
            }
            circuit.trial = false;
        }
    }

    /** An attempt ended with neither success nor failure (a refusal): a pending trial is given up. */
    private void circuitRelease(String host) {
        synchronized (circuits) {
            Circuit circuit = circuits.get(host);
            if (circuit != null) {
                circuit.trial = false;
            }
        }
    }

    // ---- the exchange -------------------------------------------------------------------------

    private Response exchange(String method, URI uri, String body, String host, int cap) throws IOException {
        long deadline = System.nanoTime() + limits.totalTimeout().toNanos();
        InetAddress[] addresses = resolve(host);
        Socket plain = connect(addresses);
        try (SSLSocket tls = (SSLSocket) wiring.tls().getSocketFactory().createSocket(plain, host, HTTPS_PORT, true)) {
            SSLParameters parameters = tls.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            parameters.setServerNames(List.of(new SNIHostName(host)));
            tls.setSSLParameters(parameters);
            tls.setSoTimeout(remainingMillis(deadline));
            tls.startHandshake();

            OutputStream out = tls.getOutputStream();
            out.write(requestBytes(method, uri, body, host));
            out.flush();
            return readResponse(new BufferedInputStream(new DeadlineStream(tls, deadline), 8192), host, cap);
        } catch (IOException | RuntimeException e) {
            closeQuietly(plain);
            throw e;
        }
    }

    /** Resolves the name once; every address must be public or the request is refused. */
    private InetAddress[] resolve(String host) throws IOException {
        InetAddress[] addresses = wiring.resolver().resolve(host);
        if (addresses == null || addresses.length == 0) {
            throw new UnknownHostException();
        }
        for (InetAddress address : addresses) {
            if (!AddressPolicy.isPublic(address)) {
                throw SourceUnavailableException.refused(host);
            }
        }
        return addresses;
    }

    private Socket connect(InetAddress[] addresses) throws IOException {
        IOException last = null;
        for (InetAddress address : addresses) {
            try {
                return wiring.connector().connect(address, HTTPS_PORT, (int) limits.connectTimeout().toMillis());
            } catch (IOException e) {
                last = e;
            }
        }
        throw last;
    }

    private static Socket plainConnect(InetAddress address, int port, int timeoutMillis) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(address, port), timeoutMillis);
            return socket;
        } catch (IOException e) {
            closeQuietly(socket);
            throw e;
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // nothing to do
        }
    }

    private static int remainingMillis(long deadlineNanos) throws SocketTimeoutException {
        long remaining = (deadlineNanos - System.nanoTime()) / 1_000_000L;
        if (remaining <= 0) {
            throw new SocketTimeoutException();
        }
        return (int) Math.min(remaining, Integer.MAX_VALUE);
    }

    private static byte[] requestBytes(String method, URI uri, String body, String host) {
        StringBuilder head = new StringBuilder()
                .append(method).append(' ').append(pathAndQuery(uri)).append(" HTTP/1.1\r\n")
                .append("Host: ").append(host).append("\r\n")
                .append("User-Agent: ").append(USER_AGENT).append("\r\n")
                .append("Accept: application/json, text/plain;q=0.9, */*;q=0.5\r\n")
                .append("Accept-Encoding: identity\r\n")
                .append("Connection: close\r\n");
        byte[] payload = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        if (body != null) {
            head.append("Content-Type: application/json\r\n")
                    .append("Content-Length: ").append(payload.length).append("\r\n");
        }
        head.append("\r\n");
        byte[] header = head.toString().getBytes(StandardCharsets.US_ASCII);
        byte[] all = new byte[header.length + payload.length];
        System.arraycopy(header, 0, all, 0, header.length);
        System.arraycopy(payload, 0, all, header.length, payload.length);
        return all;
    }

    /** Reads from the socket but never past the total deadline, however slowly the server drips. */
    private static final class DeadlineStream extends FilterInputStream {
        private final SSLSocket socket;
        private final long deadline;

        DeadlineStream(SSLSocket socket, long deadline) throws IOException {
            super(socket.getInputStream());
            this.socket = socket;
            this.deadline = deadline;
        }

        @Override
        public int read() throws IOException {
            socket.setSoTimeout(remainingMillis(deadline));
            return super.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            socket.setSoTimeout(remainingMillis(deadline));
            return super.read(b, off, len);
        }
    }

    // ---- reading the answer -------------------------------------------------------------------

    private Response readResponse(InputStream in, String host, int cap) throws IOException {
        int status;
        Map<String, String> headers;
        do {
            status = statusOf(readLine(in));
            headers = readHeaders(in);
        } while (status >= 100 && status < 200 && status != 101);

        String location = headers.get("location");
        Long retryAfter = retryAfterSeconds(headers.get("retry-after"));
        if (status < 200 || status >= 300) {
            return new Response(status, location, retryAfter, "", 0); // the body of an error is never needed
        }
        String encoding = headers.get("content-encoding");
        if (encoding != null && !encoding.isBlank() && !"identity".equalsIgnoreCase(encoding.strip())) {
            throw new MalformedResponse();
        }
        if (status == 204) {
            return new Response(status, location, retryAfter, "", 0);
        }
        byte[] body;
        String transfer = headers.get("transfer-encoding");
        if (transfer != null && transfer.toLowerCase(Locale.ROOT).contains("chunked")) {
            body = readChunked(in, host, cap);
        } else if (headers.containsKey("content-length")) {
            body = readFixed(in, host, contentLength(headers.get("content-length")), cap);
        } else {
            body = readToEnd(in, host, cap);
        }
        return new Response(status, location, retryAfter, new String(body, StandardCharsets.UTF_8), body.length);
    }

    private static int statusOf(String statusLine) throws IOException {
        if (statusLine.length() < 12 || !statusLine.startsWith("HTTP/1.")) {
            throw new MalformedResponse();
        }
        try {
            int status = Integer.parseInt(statusLine.substring(9, 12));
            if (status < 100 || status > 599) {
                throw new MalformedResponse();
            }
            return status;
        } catch (NumberFormatException e) {
            throw new MalformedResponse();
        }
    }

    private static Map<String, String> readHeaders(InputStream in) throws IOException {
        Map<String, String> headers = new HashMap<>();
        for (int count = 0;; count++) {
            String line = readLine(in);
            if (line.isEmpty()) {
                return headers;
            }
            int colon = line.indexOf(':');
            if (count >= MAX_HEADERS || colon <= 0) {
                throw new MalformedResponse();
            }
            headers.putIfAbsent(line.substring(0, colon).strip().toLowerCase(Locale.ROOT), line.substring(colon + 1).strip());
        }
    }

    /** One line, without its line ending; a line longer than {@link #MAX_LINE} or a cut-off answer is malformed. */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(64);
        while (true) {
            int b = in.read();
            if (b < 0 || line.size() >= MAX_LINE) {
                throw new MalformedResponse();
            }
            if (b == '\n') {
                byte[] bytes = line.toByteArray();
                int length = bytes.length > 0 && bytes[bytes.length - 1] == '\r' ? bytes.length - 1 : bytes.length;
                return new String(bytes, 0, length, StandardCharsets.ISO_8859_1);
            }
            line.write(b);
        }
    }

    private static long contentLength(String value) throws IOException {
        try {
            long length = Long.parseLong(value.strip());
            if (length < 0) {
                throw new MalformedResponse();
            }
            return length;
        } catch (NumberFormatException e) {
            throw new MalformedResponse();
        }
    }

    private static Long retryAfterSeconds(String value) {
        if (value == null) {
            return null;
        }
        try {
            long seconds = Long.parseLong(value.strip());
            return seconds < 0 ? null : seconds;
        } catch (NumberFormatException e) {
            return null; // an HTTP-date form is not honoured; the ordinary back-off applies
        }
    }

    private static byte[] readFixed(InputStream in, String host, long length, int cap) throws IOException {
        if (length > cap) {
            throw SourceUnavailableException.tooLarge(host);
        }
        byte[] body = in.readNBytes((int) length);
        if (body.length != length) {
            throw new MalformedResponse();
        }
        return body;
    }

    private static byte[] readToEnd(InputStream in, String host, int cap) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) >= 0; ) {
            if (body.size() + n > cap) {
                throw SourceUnavailableException.tooLarge(host);
            }
            body.write(buffer, 0, n);
        }
        return body.toByteArray();
    }

    private static byte[] readChunked(InputStream in, String host, int cap) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            int semicolon = sizeLine.indexOf(';');
            long size;
            try {
                size = Long.parseLong((semicolon < 0 ? sizeLine : sizeLine.substring(0, semicolon)).strip(), 16);
            } catch (NumberFormatException e) {
                throw new MalformedResponse();
            }
            if (size < 0) {
                throw new MalformedResponse();
            }
            if (size == 0) {
                while (!readLine(in).isEmpty()) {
                    // trailers are ignored
                }
                return body.toByteArray();
            }
            if (body.size() + size > cap) {
                throw SourceUnavailableException.tooLarge(host);
            }
            byte[] chunk = in.readNBytes((int) size);
            if (chunk.length != size || !readLine(in).isEmpty()) {
                throw new MalformedResponse();
            }
            body.write(chunk);
        }
    }
}
