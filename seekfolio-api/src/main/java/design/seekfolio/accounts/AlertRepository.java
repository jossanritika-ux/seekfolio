package design.seekfolio.accounts;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/** What an alert run reads and writes besides the searches themselves: who is to be mailed, and what was mailed. */
interface AlertRepository {

    /**
     * A user an alert may go to.
     *
     * @param email       the address; never logged
     * @param frequency   {@code AFTER_CRAWL}, {@code DAILY} or {@code WEEKLY}
     * @param lastAlertAt when the last alert went out, or {@code null} if none has
     */
    record Recipient(UserId id, String email, String frequency, Instant lastAlertAt) {

        @Override
        public String toString() {
            return "Recipient[" + id + "]";
        }
    }

    /** The users who are not being deleted, have alerts on, and have at least one saved search. */
    List<Recipient> recipients();

    /** Which of these jobs the user has already been mailed. */
    Set<String> alreadyAlerted(UserId user, Collection<String> jobIds);

    /**
     * Records that the user was mailed these jobs and moves their last alert to {@code alertedAt}, as one
     * unit. A job already recorded is left as it is.
     */
    void recordSent(UserId user, Collection<String> jobIds, Instant sentAt, Instant alertedAt);
}
