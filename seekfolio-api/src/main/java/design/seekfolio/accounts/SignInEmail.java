package design.seekfolio.accounts;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import org.springframework.web.util.HtmlUtils;

/** The HTML form of the sign-in message, filled into {@code mail/sign-in.html}. */
final class SignInEmail {

    private static final String TEMPLATE = load();

    private SignInEmail() {
    }

    static String html(String site, String link, long minutes) {
        return TEMPLATE.replace("{{site}}", HtmlUtils.htmlEscape(site))
                .replace("{{minutes}}", Long.toString(minutes))
                .replace("{{link}}", HtmlUtils.htmlEscape(link));
    }

    private static String load() {
        try (InputStream in = SignInEmail.class.getResourceAsStream("/mail/sign-in.html")) {
            if (in == null) {
                throw new IllegalStateException("mail/sign-in.html is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
