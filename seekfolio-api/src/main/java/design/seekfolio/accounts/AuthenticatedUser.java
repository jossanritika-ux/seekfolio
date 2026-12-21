package design.seekfolio.accounts;

/**
 * Who a request is signed in as, read from the database for each request (never from the cookie).
 *
 * @param id             the user
 * @param email          the lower-case address; never logged
 * @param alertFrequency {@code AFTER_CRAWL}, {@code DAILY} or {@code WEEKLY}
 */
public record AuthenticatedUser(UserId id, String email, String alertFrequency) {

    /** Printed by a logger that is handed the whole principal: the id only, never the address. */
    @Override
    public String toString() {
        return "AuthenticatedUser[" + id + "]";
    }
}
