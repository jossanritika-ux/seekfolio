package design.seekfolio.accounts;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Sign in button on a real server. MockMvc hands the handler its parameters directly, so it cannot
 * show a filter that consumes a form body before the container has read the token out of it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "seekfolio.accounts.dev-sign-in-enabled=true",
        "logging.level.org.springframework.test.web.servlet.TestDispatcherServlet=INFO"
})
class SignInButtonServerIT extends AccountsIntegrationTest {

    @LocalServerPort
    private int port;

    @Test
    void pressingTheButtonSignsInFromTheFormBody() throws Exception {
        askForLink("ann@example.com");

        HttpResponse<Void> answer = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/email/verify"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString("token=" + lastToken()))
                        .build(),
                HttpResponse.BodyHandlers.discarding());

        assertThat(answer.headers().firstValue("Location").orElse("")).doesNotContain("login=expired");
        assertThat(answer.headers().firstValue("Set-Cookie")).isPresent();
    }
}
