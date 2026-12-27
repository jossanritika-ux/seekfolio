package design.seekfolio.accounts;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What a signed-in user keeps: {@code GET /api/me/state}, {@code PUT /api/me/state/profile},
 * {@code PUT}/{@code DELETE /api/me/state/resume} (a PUT needs an active {@code resume_storage} consent, else
 * {@code 403 consent_required}), {@code PUT}/{@code DELETE /api/me/state/consent/{purpose}}, {@code PUT /api/me/state/fit-rules}, saved jobs under {@code /api/me/saved/{jobId}} and applications
 * under {@code /api/me/applications}. The user is always the session's; no request names one.
 * An id of something that is not the caller's answers {@code 404 {"error":"not_found"}}, the same as
 * an id that does not exist, never 403. The CSRF header on every change is enforced by
 * {@link CsrfHeaderFilter} before a request gets here. Bodies are read here with a 64 KB cap, not bound
 * by Spring, so an oversized one is never held in memory.
 */
@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/me")
class StateController {

    private static final ResponseEntity<Map<String, String>> NOT_FOUND = json(HttpStatus.NOT_FOUND, Map.of("error", "not_found"));

    private final StateService state;
    private final DemandCheck demand;

    StateController(StateService state, DemandCheck demand) {
        this.state = state;
        this.demand = demand;
    }

    @GetMapping("/state")
    ResponseEntity<JsonNode> get(@AuthenticationPrincipal AuthenticatedUser user) {
        return json(HttpStatus.OK, state.state(user.id()));
    }

    @PutMapping("/state/profile")
    ResponseEntity<JsonNode> putProfile(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest request)
            throws IOException {
        StateValidator validator = state.validator();
        return json(HttpStatus.OK, state.saveProfile(user.id(), validator.profile(validator.readBody(request.getInputStream()))));
    }

    @PutMapping("/state/resume")
    ResponseEntity<JsonNode> putResume(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest request)
            throws IOException {
        StateValidator validator = state.validator();
        return json(HttpStatus.OK, state.saveResume(user.id(), validator.resume(validator.readBody(request.getInputStream()))));
    }

    @DeleteMapping("/state/resume")
    ResponseEntity<Void> deleteResume(@AuthenticationPrincipal AuthenticatedUser user) {
        state.deleteResume(user.id());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PutMapping("/state/consent/{purpose}")
    ResponseEntity<Void> putConsent(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String purpose,
            HttpServletRequest request) throws IOException {
        StateValidator validator = state.validator();
        String policyVersion = validator.policyVersion(validator.readBody(request.getInputStream()));
        state.grantConsent(user.id(), validator.consentPurpose(purpose), policyVersion);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @DeleteMapping("/state/consent/{purpose}")
    ResponseEntity<Void> deleteConsent(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String purpose) {
        state.withdrawConsent(user.id(), state.validator().consentPurpose(purpose));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PutMapping("/state/fit-rules")
    ResponseEntity<JsonNode> putFitRules(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest request)
            throws IOException {
        StateValidator validator = state.validator();
        JsonNode saved = state.saveFitRules(user.id(), validator.fitRules(validator.readBody(request.getInputStream())));
        // After the save has committed; the check never fails it.
        demand.afterSave(user.id(), saved.path("confirmed").asBoolean(false));
        return json(HttpStatus.OK, saved);
    }

    @PostMapping("/saved/{jobId}")
    ResponseEntity<Void> save(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String jobId) {
        state.saveJob(user.id(), state.validator().jobId(jobId));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @DeleteMapping("/saved/{jobId}")
    ResponseEntity<?> unsave(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String jobId) {
        // A malformed id cannot be anyone's saved job: the same answer as an id that is not saved.
        if (!StateValidator.isJobId(jobId) || !state.unsaveJob(user.id(), jobId)) {
            return NOT_FOUND;
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/applications")
    ResponseEntity<JsonNode> addApplication(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest request)
            throws IOException {
        StateValidator validator = state.validator();
        return json(HttpStatus.CREATED,
                state.addApplication(user.id(), validator.newApplication(validator.readBody(request.getInputStream()))));
    }

    @PutMapping("/applications/{id}")
    ResponseEntity<?> changeApplication(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id,
            HttpServletRequest request) throws IOException {
        StateValidator validator = state.validator();
        // The body is checked first, so a hostile body is refused the same whoever the id belongs to.
        StateValidator.ApplicationInput input = validator.changedApplication(validator.readBody(request.getInputStream()));
        Optional<UUID> uuid = applicationId(id);
        Optional<JsonNode> changed = uuid.flatMap(value -> state.changeApplication(user.id(), value, input));
        return changed.<ResponseEntity<?>>map(body -> json(HttpStatus.OK, body)).orElse(NOT_FOUND);
    }

    @DeleteMapping("/applications/{id}")
    ResponseEntity<?> deleteApplication(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id) {
        Optional<UUID> uuid = applicationId(id);
        if (uuid.isEmpty() || !state.deleteApplication(user.id(), uuid.get())) {
            return NOT_FOUND;
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(StateValidator.Rejected.class)
    ResponseEntity<Map<String, String>> rejected(StateValidator.Rejected e) {
        return json(HttpStatus.valueOf(e.status()), Map.of("error", e.code()));
    }

    private static Optional<UUID> applicationId(String text) {
        if (text.length() != 36) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(text));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static <T> ResponseEntity<T> json(HttpStatus status, T body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
