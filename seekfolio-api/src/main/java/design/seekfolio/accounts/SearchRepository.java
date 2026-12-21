package design.seekfolio.accounts;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import design.seekfolio.accounts.SavedSearch.Filters;

/**
 * A user's saved searches and alert frequency. Every method acts for one user id; another user's search
 * is never found, changed or removed.
 */
interface SearchRepository {

    /** The user's searches, oldest first. */
    List<SavedSearch> searchesOf(UserId user);

    /**
     * Stores a search unless the user already has {@code max}. The count and the insert are one unit under a
     * lock on the user's row, so two requests arriving together cannot both take the last place.
     *
     * @return the stored search, or empty when the user is at the limit
     */
    Optional<SavedSearch> addWithinLimit(UserId user, UUID id, String name, Filters filters, Instant now, int max);

    /** Removes the user's search; {@code false} when there is no such search of theirs. */
    boolean delete(UserId user, UUID id);

    /**
     * Sets how often the user is emailed ({@code AFTER_CRAWL}, {@code DAILY}, {@code WEEKLY}) or switches
     * alerts off ({@code OFF}); {@code false} when the user does not exist or is being deleted.
     */
    boolean setAlertFrequency(UserId user, String frequency);
}
