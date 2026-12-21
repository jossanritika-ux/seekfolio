package design.seekfolio.shared;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Who a request is signed in as, handed from the sign-in filter to the modules below it without them
 * knowing anything of accounts: the filter leaves the user's id (text; no address, no session value)
 * in a request attribute, and a module that wants to ration per user reads it here.
 */
public final class SignedInUser {

    /** The request attribute that holds the signed-in user's id. */
    public static final String ID_ATTRIBUTE = SignedInUser.class.getName() + ".id";

    private SignedInUser() {
    }

    /** The signed-in user's id, or {@code null} when the request is anonymous. */
    public static String idOf(HttpServletRequest request) {
        return request.getAttribute(ID_ATTRIBUTE) instanceof String id ? id : null;
    }
}
