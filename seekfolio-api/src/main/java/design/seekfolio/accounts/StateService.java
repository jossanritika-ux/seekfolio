package design.seekfolio.accounts;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import design.seekfolio.accounts.StateRepository.StoredApplication;
import design.seekfolio.accounts.StateValidator.ApplicationInput;
import design.seekfolio.accounts.StateValidator.FitRulesInput;
import design.seekfolio.shared.JacksonConfig;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A user's saved state. Every method acts for one user id, taken from the session and nowhere else;
 * what is not that user's is reported as {@link Optional#empty()} or {@code false}, the same as what
 * does not exist, so nothing here can tell one user that another user's row is there.
 */
@Service
@ConditionalOnWebApplication
class StateService {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private final StateRepository repository;
    private final StateValidator validator;
    private final DataCipher cipher;
    private final Clock clock;
    private final ObjectMapper mapper = JacksonConfig.hardenedMapper();

    StateService(StateRepository repository, DataCipher cipher, Clock clock) {
        this.repository = repository;
        this.cipher = cipher;
        this.validator = new StateValidator();
        this.clock = clock;
    }

    StateValidator validator() {
        return validator;
    }

    /**
     * {@code {"profile", "resume", "fitRules", "saved": [...], "applications": [...], "consents": {...}}};
     * the first three are {@code null} until stored, {@code consents} is empty until one is recorded.
     */
    @Transactional(readOnly = true)
    public ObjectNode state(UserId user) {
        ObjectNode state = JSON.objectNode();
        state.set("profile", repository.findProfile(user).map(stored -> parse(cipher.open(user, DataCipher.PROFILE, stored))).orElse(JSON.nullNode()));
        state.set("resume", repository.findResume(user).map(stored -> resume(user, stored)).orElse(JSON.nullNode()));
        state.set("fitRules", repository.findFitRules(user).map(this::fitRules).orElse(JSON.nullNode()));
        ArrayNode saved = state.putArray("saved");
        repository.savedJobs(user).forEach(saved::add);
        ArrayNode applications = state.putArray("applications");
        repository.applications(user).forEach(application -> applications.add(application(application)));
        ObjectNode consents = state.putObject("consents");
        repository.consents(user).forEach(consent -> {
            ObjectNode node = consents.putObject(consent.purpose());
            node.put("policyVersion", consent.policyVersion());
            node.put("grantedAt", consent.grantedAt().toString());
            node.put("withdrawnAt", consent.withdrawnAt() == null ? null : consent.withdrawnAt().toString());
        });
        return state;
    }

    @Transactional
    public JsonNode saveProfile(UserId user, ObjectNode profile) {
        repository.upsertProfile(user, cipher.seal(user, DataCipher.PROFILE, profile.toString()), clock.instant());
        return profile;
    }

    /** Replaces the user's resume text lines; the original file is never sent here. Refused without an active consent. */
    @Transactional
    public JsonNode saveResume(UserId user, ObjectNode resume) {
        if (!repository.hasActiveConsent(user, StateValidator.RESUME_STORAGE)) {
            throw new StateValidator.Rejected("consent_required", 403);
        }
        repository.upsertResume(user, cipher.seal(user, DataCipher.RESUME, resume.toString()), clock.instant());
        return repository.findResume(user).map(stored -> resume(user, stored)).orElseThrow(() -> new AccountException("resume write failed"));
    }

    /** Deleting the resume is also the withdrawal of the consent to keep it. */
    @Transactional
    public void deleteResume(UserId user) {
        repository.deleteResume(user);
        repository.withdrawConsent(user, StateValidator.RESUME_STORAGE, clock.instant());
    }

    /** Records or renews a consent for one purpose, at the policy version the user was shown. */
    @Transactional
    public void grantConsent(UserId user, String purpose, String policyVersion) {
        repository.grantConsent(user, purpose, policyVersion, clock.instant());
    }

    /** Records a withdrawal; withdrawing the consent to store the resume also removes the resume. */
    @Transactional
    public void withdrawConsent(UserId user, String purpose) {
        if (StateValidator.RESUME_STORAGE.equals(purpose)) {
            repository.deleteResume(user);
        }
        repository.withdrawConsent(user, purpose, clock.instant());
    }

    private JsonNode resume(UserId user, StateRepository.StoredResume stored) {
        ObjectNode node = (ObjectNode) parse(cipher.open(user, DataCipher.RESUME, stored.json()));
        node.put("updatedAt", stored.updatedAt().toString());
        return node;
    }

    @Transactional
    public JsonNode saveFitRules(UserId user, FitRulesInput rules) {
        repository.upsertFitRules(user, rules.version(), rules.data().toString(), rules.confirmed(), clock.instant());
        return repository.findFitRules(user).map(this::fitRules).orElseThrow(() -> new AccountException("fit rules write failed"));
    }

    /** The stored rules with the user's confirmation in them, as the app sends and reads them. */
    private JsonNode fitRules(StateRepository.FitRules stored) {
        JsonNode parsed = parse(stored.json());
        if (parsed instanceof ObjectNode object) {
            object.put("confirmed", stored.confirmed());
        }
        return parsed;
    }

    /** Saves a job; saving one that is already saved is not an error and does not count twice. */
    @Transactional
    public void saveJob(UserId user, String jobId) {
        repository.lockUser(user);
        if (repository.saveJob(user, jobId, clock.instant())) {
            // Counted after the insert, under the user's lock: one over the maximum rolls the save back.
            validator.checkRoomForSavedJob(repository.countSaved(user) - 1);
        }
    }

    /** @return whether the user had saved this job */
    @Transactional
    public boolean unsaveJob(UserId user, String jobId) {
        return repository.unsaveJob(user, jobId);
    }

    @Transactional
    public JsonNode addApplication(UserId user, ApplicationInput input) {
        repository.lockUser(user);
        validator.checkRoomForApplication(repository.countApplications(user));
        Instant now = clock.instant();
        UUID id = UUID.randomUUID();
        repository.insertApplication(user, id, input.jobId(), input.status(),
                input.timeline() == null ? "[]" : input.timeline().toString(), now);
        return application(new StoredApplication(id, input.jobId(), input.status(),
                input.timeline() == null ? "[]" : input.timeline().toString(), now, now));
    }

    /** The changed application, or empty when this user has none with that id. */
    @Transactional
    public Optional<JsonNode> changeApplication(UserId user, UUID id, ApplicationInput input) {
        return repository.updateApplication(user, id, input.status(),
                input.timeline() == null ? null : input.timeline().toString(), clock.instant()).map(this::application);
    }

    /** @return whether the user had such an application */
    @Transactional
    public boolean deleteApplication(UserId user, UUID id) {
        return repository.deleteApplication(user, id);
    }

    private ObjectNode application(StoredApplication stored) {
        ObjectNode node = JSON.objectNode();
        node.put("id", stored.id().toString());
        node.put("jobId", stored.jobId());
        node.put("status", stored.status());
        node.set("timeline", parse(stored.timelineJson()));
        node.put("createdAt", stored.createdAt().toString());
        node.put("updatedAt", stored.updatedAt().toString());
        return node;
    }

    private JsonNode parse(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            // Stored by this service as valid JSON; if it ever is not, say so without the content.
            throw new AccountException("stored state is not readable");
        }
    }
}
