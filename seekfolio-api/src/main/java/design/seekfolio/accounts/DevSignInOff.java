package design.seekfolio.accounts;

import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What {@code POST /api/auth/dev} answers while the developer sign-in switch is off: 404, as for any
 * path that does not exist. (Without it the router would say 405, because the static-file handler only
 * knows GET; that would hint at an endpoint that is not there.)
 */
@RestController
@ConditionalOnWebApplication
@ConditionalOnProperty(prefix = "seekfolio.accounts", name = "dev-sign-in-enabled", havingValue = "false", matchIfMissing = true)
@RequestMapping("/api/auth/dev")
class DevSignInOff {

    @PostMapping
    ResponseEntity<Map<String, String>> notFound() {
        return AuthController.error(HttpStatus.NOT_FOUND, "not_found");
    }
}
