package design.seekfolio.accounts;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The body cap on its own, without a server: what it refuses, what it lets through unchanged, and that a
 * body it has read is still there for the handler. The cap used here is small so the test can be read;
 * the real one is {@code seekfolio.api.body.max-size}.
 */
class RequestBodyLimitFilterTest {

    private static final int CAP = 16;
    private static final String TOO_LARGE = "{\"error\":\"too_large\"}";

    private final RequestBodyLimitFilter filter = new RequestBodyLimitFilter(CAP);

    @Test
    void aBodyWithinTheCapReachesTheHandlerUnchanged() throws Exception {
        MockHttpServletRequest request = post("/api/jobs/search", "{\"q\":\"design\"}");
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).as("the request went on").isNotNull();
        assertThat(new String(chain.getRequest().getInputStream().readAllBytes()))
                .as("and the handler reads the same bytes").isEqualTo("{\"q\":\"design\"}");
    }

    @Test
    void aBodyOfExactlyTheCapIsStillAllowed() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(post("/api/jobs/search", "x".repeat(CAP)), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void aDeclaredContentLengthOverTheCapIsRefusedWithoutReadingTheBody() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(post("/api/jobs/search", "x".repeat(CAP + 1)), response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString()).isEqualTo(TOO_LARGE);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(chain.getRequest()).as("nothing downstream saw it").isNull();
    }

    /** A chunked body has no Content-Length at all, and one that is declared may be a lie. */
    @Test
    void aBodyWithNoContentLengthIsCappedWhileItIsRead() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        Streamed request = new Streamed("POST", "/api/jobs/search", "x".repeat(10_000).getBytes());

        filter.doFilter(request, response, chain);

        assertThat(request.contentLengthWasUnknown()).isTrue();
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString()).isEqualTo(TOO_LARGE);
        assertThat(chain.getRequest()).isNull();
        assertThat(request.read).as("at most one byte past the cap is ever held").isLessThanOrEqualTo(CAP + 1);
    }

    @Test
    void aStreamedBodyWithinTheCapGoesOnWithItsBytes() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        Streamed request = new Streamed("PUT", "/api/me/state/profile", "{\"name\":\"Ann\"}".getBytes());

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(new String(chain.getRequest().getInputStream().readAllBytes())).isEqualTo("{\"name\":\"Ann\"}");
    }

    @Test
    void whatIsNotAWriteUnderApiIsNotTouched() throws Exception {
        for (MockHttpServletRequest request : new MockHttpServletRequest[] {
                post("/api/jobs", null),                                  // no body at all
                request("GET", "/api/jobs", "x".repeat(10_000)),           // a GET, whatever it carries
                request("DELETE", "/api/me/state/resume", "x".repeat(10_000)),
                request("POST", "/index.html", "x".repeat(10_000)),        // the static site
                request("POST", "/apiary/things", "x".repeat(10_000))}) {  // not /api/, only starts like it
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(request, new MockHttpServletResponse(), chain);

            assertThat(chain.getRequest()).as(request.getMethod() + " " + request.getRequestURI()).isNotNull();
        }
    }

    private static MockHttpServletRequest post(String path, String body) {
        return request("POST", path, body);
    }

    private static MockHttpServletRequest request(String method, String path, String body) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRequestURI(path);
        request.setContentType("application/json");
        if (body != null) {
            request.setContent(body.getBytes());
        }
        return request;
    }

    /** A request whose length is not known in advance, as a chunked one is not, counting what is read of it. */
    private static final class Streamed extends MockHttpServletRequest {

        private final ByteArrayInputStream body;
        private int read;

        Streamed(String method, String path, byte[] body) {
            super(method, path);
            setRequestURI(path);
            setContentType("application/json");
            this.body = new ByteArrayInputStream(body);
        }

        boolean contentLengthWasUnknown() {
            return getContentLengthLong() < 0;
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ServletInputStream() {

                @Override
                public int read() {
                    int next = body.read();
                    if (next >= 0) {
                        read++;
                    }
                    return next;
                }

                @Override
                public int read(byte[] into, int offset, int length) throws IOException {
                    int got = body.read(into, offset, length);
                    if (got > 0) {
                        read += got;
                    }
                    return got;
                }

                @Override
                public boolean isFinished() {
                    return body.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }
    }
}
