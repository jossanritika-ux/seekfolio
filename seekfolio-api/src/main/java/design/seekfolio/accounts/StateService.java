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
    private final Clock clock;
    private final ObjectMapper mapper = JacksonConfig.hardenedMapper();

    StateService(StateRepository repository, Clock clock) {
        this.repository = repository;
        this.validator = new StateValidator();
        this.clock = clock;
    }

    StateValidator validator() {
        return validator;
    }

    /** {@code {"profile", "resume", "fitRules", "saved": [...], "applications": [...]}}; the first three are {@code null} until stored. */
    @Transactional(readOnly = true)
    public ObjectNode state(UserId user) {
        ObjectNode state = JSON.objectNode();
        state.set("profile", repository.findProfile(user).map(this::parse).orElse(JSON.nullNode()));
        state.set("resume", repository.findResume(user).map(this::resume).orElse(JSON.nullNode()));
        state.set("fitRules", repository.findFitRules(user).map(this::fitRules).orElse(JSON.nullNode()));
        ArrayNode saved = state.putArray("saved");
        repository.savedJobs(user).forEach(saved::add);
        ArrayNode applications = state.putArray("applications");
        repository.applications(user).forEach(application -> applications.add(application(application)));
        return state;
    }

    @Transactional
    public JsonNode saveProfile(UserId user, ObjectNode profile) {
        repository.upsertProfile(user, profile.toString(), clock.instant());
        return profile;
    }

    /** Replaces the user's resume text lines; the original file is never sent here. */
    @Transactional
    public JsonNode saveResume(UserId user, ObjectNode resume) {
        repository.upsertResume(user, resume.toString(), clock.instant());
        return repository.findResume(user).map(this::resume).orElseThrow(() -> new AccountException("resume write failed"));
    }

    @Transactional
    public void deleteResume(UserId user) {
        repository.deleteResume(user);
    }

    private JsonNode resume(StateRepository.StoredResume stored) {
        ObjectNode node = (ObjectNode) parse(stored.json());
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
