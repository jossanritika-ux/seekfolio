package design.seekfolio.accounts;

import java.io.IOException;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code PUT /api/me/alerts {"frequency": "AFTER_CRAWL" | "DAILY" | "WEEKLY" | "OFF"}}: how often the
 * signed-in user is emailed about new jobs that match their saved searches. {@code OFF} is what the
 * unsubscribe link in every alert sets; the user can set it, or turn alerts back on, here. The user is
 * always the session's.
 */
@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/me/alerts")
class AlertSettingsController {

    private final SearchRepository searches;
    private final SearchValidator validator = new SearchValidator();

    AlertSettingsController(SearchRepository searches) {
        this.searches = searches;
    }

    @PutMapping
    ResponseEntity<Map<String, String>> put(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest request)
            throws IOException {
        String frequency = validator.alertFrequency(validator.readBody(request.getInputStream()));
        if (!searches.setAlertFrequency(user.id(), frequency)) {
            return json(HttpStatus.NOT_FOUND, Map.of("error", "not_found"));
        }
        return json(HttpStatus.OK, Map.of("frequency", frequency));
    }

    @ExceptionHandler(StateValidator.Rejected.class)
    ResponseEntity<Map<String, String>> rejected(StateValidator.Rejected e) {
        return json(HttpStatus.valueOf(e.status()), Map.of("error", e.code()));
    }

    private static ResponseEntity<Map<String, String>> json(HttpStatus status, Map<String, String> body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
