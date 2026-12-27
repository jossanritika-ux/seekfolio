package design.seekfolio.accounts;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Everything a user keeps: profile, resume, fit rules, saved jobs, applications. Every method takes the
 * signed-in user's id and touches only that user's rows; an id that belongs to someone else behaves
 * exactly like an id that does not exist.
 */
interface StateRepository {

    /** A stored fit-rules document. */
    record FitRules(int version, String json, boolean confirmed) {
    }

    /** A stored application; {@code timelineJson} is a JSON array. */
    record StoredApplication(UUID id, String jobId, String status, String timelineJson, Instant createdAt,
            Instant updatedAt) {
    }

    /**
     * Takes the user's row lock until the transaction ends, so two requests adding to the same user's
     * lists count and insert one after the other and the per-user maximum holds.
     */
    void lockUser(UserId user);

    Optional<String> findProfile(UserId user);

    void upsertProfile(UserId user, String json, Instant now);

    /** The stored resume as JSON text and when it was stored. */
    record StoredResume(String json, Instant updatedAt) {
    }

    Optional<StoredResume> findResume(UserId user);

    /** What the user agreed to for one purpose; {@code withdrawnAt} is {@code null} while it stands. */
    record Consent(String purpose, String policyVersion, Instant grantedAt, Instant withdrawnAt) {
    }

    List<Consent> consents(UserId user);

    boolean hasActiveConsent(UserId user, String purpose);

    /** Records (or renews) the consent: granted now, not withdrawn. */
    void grantConsent(UserId user, String purpose, String policyVersion, Instant now);

    /** Records the withdrawal of a consent that stands; one that is not there, or already withdrawn, is left as it is. */
    void withdrawConsent(UserId user, String purpose, Instant now);

    void upsertResume(UserId user, String json, Instant now);

    /** Removes the user's resume; one that is not there is not an error. */
    void deleteResume(UserId user);

    Optional<FitRules> findFitRules(UserId user);

    /** @param confirmed the user's confirmation, or {@code null} to keep the stored one (false for a first save) */
    void upsertFitRules(UserId user, int version, String json, Boolean confirmed, Instant now);

    /** The user's saved job ids, newest first. */
    List<String> savedJobs(UserId user);

    int countSaved(UserId user);

    /** @return whether the job was newly saved ({@code false}: it already was) */
    boolean saveJob(UserId user, String jobId, Instant now);

    /** @return whether the user had saved it */
    boolean unsaveJob(UserId user, String jobId);

    List<StoredApplication> applications(UserId user);

    int countApplications(UserId user);

    void insertApplication(UserId user, UUID id, String jobId, String status, String timelineJson, Instant now);

    /** @param timelineJson the new timeline, or {@code null} to keep the stored one */
    Optional<StoredApplication> updateApplication(UserId user, UUID id, String status, String timelineJson, Instant now);

    /** @return whether the user had such an application */
    boolean deleteApplication(UserId user, UUID id);
}
