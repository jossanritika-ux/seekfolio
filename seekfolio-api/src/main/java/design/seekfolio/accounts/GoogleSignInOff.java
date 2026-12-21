package design.seekfolio.accounts;

import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.NoneNestedConditions;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What {@code GET /api/auth/google} and its callback answer while Google sign-in is off (no client id or
 * secret): 404, as for any path that does not exist, and nothing of the OAuth client is started.
 */
@RestController
@ConditionalOnWebApplication
@Conditional(GoogleSignInOff.Off.class)
@RequestMapping("/api/auth/google")
class GoogleSignInOff {

    /** Holds when {@link GoogleSignInEnabled} does not. */
    static final class Off extends NoneNestedConditions {

        Off() {
            super(ConfigurationPhase.PARSE_CONFIGURATION);
        }

        @Conditional(GoogleSignInEnabled.class)
        static final class Enabled {
        }
    }

    @GetMapping({"", "/callback"})
    ResponseEntity<Map<String, String>> notFound() {
        return AuthController.error(HttpStatus.NOT_FOUND, "not_found");
    }
}
