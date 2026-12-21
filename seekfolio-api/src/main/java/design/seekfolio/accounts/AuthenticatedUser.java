package design.seekfolio.accounts;

/**
 * Who a request is signed in as, read from the database for each request (never from the cookie).
 *
 * @param id             the user
 * @param email          the lower-case address; never logged
 * @param alertFrequency {@code AFTER_CRAWL}, {@code DAILY}, {@code WEEKLY} or {@code OFF}
 * @param alertConsentAt when the user last chose to receive alerts, or {@code null} if never
 */
public record AuthenticatedUser(UserId id, String email, String alertFrequency, java.time.Instant alertConsentAt) {

    /** Printed by a logger that is handed the whole principal: the id only, never the address. */
    @Override
    public String toString() {
        return "AuthenticatedUser[" + id + "]";
    }
}
