package design.seekfolio.accounts;

import java.util.Map;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/alerts/unsubscribe?token=...}: the link in every alert email. No session is needed (it is
 * opened from a mail client); the signed token ({@link UnsubscribeTokens}) is the credential and names the
 * user. {@code GET} is the link a person clicks, {@code POST} is the one-click request a mail client sends
 * for {@code List-Unsubscribe-Post: List-Unsubscribe=One-Click} (RFC 8058). Either one switches the user's
 * alerts {@code OFF} and answers {@code 200}. A token that is malformed, forged or expired changes nothing
 * and answers {@code 400 {"error":"invalid_link"}}, with no reason. An answer never says whether the user
 * still exists.
 */
@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/alerts/unsubscribe")
class UnsubscribeController {

    private final UnsubscribeTokens tokens;
    private final SearchRepository searches;

    UnsubscribeController(UnsubscribeTokens tokens, SearchRepository searches) {
        this.tokens = tokens;
        this.searches = searches;
    }

    @GetMapping
    ResponseEntity<?> unsubscribeByLink(@RequestParam(name = "token", required = false) String token) {
        return unsubscribe(token);
    }

    @PostMapping
    ResponseEntity<?> unsubscribeOneClick(@RequestParam(name = "token", required = false) String token) {
        return unsubscribe(token);
    }

    private ResponseEntity<?> unsubscribe(String token) {
        Optional<UserId> user = tokens.verify(token);
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).cacheControl(CacheControl.noStore())
                    .contentType(MediaType.APPLICATION_JSON).body(Map.of("error", "invalid_link"));
        }
        searches.setAlertFrequency(user.get(), "OFF");
        // The token is in the address of this page: do not let it leave in a Referer header.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer")
                .contentType(MediaType.TEXT_PLAIN)
                .body("You are unsubscribed from SeekFolio alert emails. You can turn them back on in your account settings.\n");
    }
}
