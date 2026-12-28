package design.seekfolio.accounts;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The size of a request body under {@code /api}, enforced before anything parses it.
 *
 * <p>A writing endpoint binds its body with Jackson ({@code @RequestBody}) or reads the stream itself, and
 * the mapper {@link design.seekfolio.shared.JacksonConfig} builds allows a 40 MB document with 5 MB strings
 * — a limit sized for a job board's posting list, not for a request a visitor sends. The limits a handler
 * applies afterwards (the lists a search trims, the per-caller request budget) all run after the document is
 * already in memory, and the container runs with a 300 MB heap, so one request could exhaust it. This filter
 * is the thing that runs first.
 *
 * <ul>
 *   <li>{@code POST}, {@code PUT} and {@code PATCH} under {@code /api} are capped at
 *       {@code seekfolio.api.body.max-size} (64 KB by default). Anything else — every {@code GET}, a
 *       {@code DELETE}, which carries no body, and the static site — passes through untouched.</li>
 *   <li>A declared {@code Content-Length} over the cap is refused at once, without reading a byte.</li>
 *   <li>With no {@code Content-Length} (a chunked body), or with one that lies, the cap is enforced while
 *       reading: at most the cap plus one byte is ever held, and a body that reaches that is refused.</li>
 *   <li>A body within the cap is buffered and handed on, so the handler reads it exactly as before. No
 *       endpoint under {@code /api} reads form parameters or an upload from its body — every one takes a
 *       JSON document ({@code @RequestBody}) or the raw stream ({@code StateValidator.readBody}); the two
 *       {@code @RequestParam} readers (the contacts proxy, the unsubscribe link) take theirs from the query
 *       string, which this filter does not touch.</li>
 * </ul>
 *
 * <p>It is placed before {@link SessionAuthenticationFilter}, so an anonymous caller cannot make the server
 * hold a large body either: an oversized body is refused whether or not the request would have signed in.
 * The answer is the API's fixed shape, {@code {"error":"too_large"}} with status 413, the same pair
 * {@code StateValidator} already returns for a document over 64 KB.
 */
final class RequestBodyLimitFilter extends OncePerRequestFilter {

    static final String CODE = "too_large";
    static final int STATUS = 413;

    private static final Set<String> CAPPED_METHODS = Set.of("POST", "PUT", "PATCH");
    private static final String API_PREFIX = "/api/";

    private final int maxBytes;

    RequestBodyLimitFilter(long maxBytes) {
        this.maxBytes = (int) Math.min(maxBytes, Integer.MAX_VALUE - 8L);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !CAPPED_METHODS.contains(request.getMethod())
                || path == null || !(path.equals("/api") || path.startsWith(API_PREFIX));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > maxBytes) {
            SecurityConfiguration.writeError(response, STATUS, CODE);
            return;
        }
        // A form's fields are parsed by the container from its own stream, which a wrapper cannot replace: reading
        // it here would leave the sign-in button's token empty. The container caps forms itself
        // (server.tomcat.max-http-form-post-size).
        String type = request.getContentType();
        if (type != null && type.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded")) {
            chain.doFilter(request, response);
            return;
        }
        // One byte past the cap is enough to know the body is too large, whatever Content-Length claimed.
        byte[] body = request.getInputStream().readNBytes(maxBytes + 1);
        if (body.length > maxBytes) {
            SecurityConfiguration.writeError(response, STATUS, CODE);
            return;
        }
        chain.doFilter(new BufferedBody(request, body), response);
    }

    /** The request again, with the body already read, so the handler reads the same bytes it would have. */
    private static final class BufferedBody extends HttpServletRequestWrapper {

        private final byte[] body;

        BufferedBody(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream bytes = new ByteArrayInputStream(body);
            return new ServletInputStream() {

                @Override
                public int read() {
                    return bytes.read();
                }

                @Override
                public int read(byte[] into, int offset, int length) {
                    return bytes.read(into, offset, length);
                }

                @Override
                public int available() {
                    return bytes.available();
                }

                @Override
                public boolean isFinished() {
                    return bytes.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("the body is already read");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            Charset charset = StandardCharsets.UTF_8;
            if (encoding != null) {
                try {
                    charset = Charset.forName(encoding);
                } catch (RuntimeException e) {
                    charset = StandardCharsets.UTF_8;
                }
            }
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }
}
