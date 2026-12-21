package design.seekfolio.accounts;

/** The saved fit rules are not in a shape this code knows. Carries no content, so it is safe to log. */
class UnreadableFitRulesException extends RuntimeException {

    UnreadableFitRulesException() {
        super("fit rules are not in a known shape");
    }
}
