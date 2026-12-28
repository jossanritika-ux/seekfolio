package design.seekfolio.accounts;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import org.springframework.web.util.HtmlUtils;

/**
 * The two pages {@code GET /api/auth/email/verify} renders: {@code web/sign-in-confirm.html}, which asks
 * the person to press a button, and {@code web/sign-in-expired.html}, the one neutral answer for a link
 * that does not work. Both reuse the site's own {@code tokens.css}, {@code styles.css} and
 * {@code legal.css} (the API and the site are one origin behind the reverse proxy) and carry no script
 * and no analytics at all, so they behave identically with JavaScript switched off.
 */
final class SignInConfirmPage {

    /** What stands in for the hidden local part of an address. Three dots, not a count of characters. */
    private static final String HIDDEN = "•••";

    private static final String CONFIRM = load("/web/sign-in-confirm.html");
    private static final String EXPIRED = load("/web/sign-in-expired.html");

    private SignInConfirmPage() {
    }

    /**
     * The confirm page for a live token.
     *
     * @param token          the emailed token, which goes back out in a hidden field so that the POST,
     *                       not the GET, is what spends it
     * @param maskedAddress  the address in the form {@link #mask} returns; never the whole address
     */
    static String confirm(String token, String maskedAddress, long minutes) {
        return CONFIRM.replace("{{address}}", escape(maskedAddress))
                .replace("{{token}}", escape(token))
                .replace("{{minutes}}", Long.toString(minutes));
    }

    /**
     * The HTML-special characters escaped and nothing else. The encoding argument matters: the one-argument
     * {@code htmlEscape} also turns every non-ASCII character into an entity, which would write the mask's
     * bullets out as {@code &bull;}. The page is served as UTF-8, so they can stay as themselves.
     */
    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value, StandardCharsets.UTF_8.name());
    }

    /** The one page every link that does not work gets, whatever is wrong with it. */
    static String expired() {
        return EXPIRED;
    }

    /**
     * An address with its local part hidden past the first character: {@code ann@example.com} becomes
     * {@code a•••@example.com}. The holder of the link already has the link, so this tells them nothing
     * they could not already see; the whole address is never written to the page. The domain is kept so
     * that someone with two addresses can tell which one the link is for. The filler is a fixed three
     * dots, so the length of the local part does not leak either.
     */
    static String mask(String email) {
        int at = email.indexOf('@');
        if (at < 1) {
            return HIDDEN;
        }
        return email.charAt(0) + HIDDEN + email.substring(at);
    }

    private static String load(String resource) {
        try (InputStream in = SignInConfirmPage.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException(resource + " is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
