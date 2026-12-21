package design.seekfolio.accounts;

import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/me}: who is signed in, and the CSRF value the page must send in
 * {@code X-SeekFolio-CSRF} on every request that changes state. An anonymous request never gets here
 * (401 from the security chain).
 */
@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/me")
class MeController {

    @GetMapping
    ResponseEntity<Map<String, String>> me(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest request) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("id", user.id().toString());
        body.put("email", user.email());
        body.put("alertFrequency", user.alertFrequency());
        body.put("alertConsentAt", user.alertConsentAt() == null ? null : user.alertConsentAt().toString());
        body.put("csrf", (String) request.getAttribute(SessionAuthenticationFilter.CSRF_ATTRIBUTE));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
