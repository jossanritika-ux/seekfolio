package design.seekfolio.ingest;

/**
 * Pieces of JavaScript regex semantics that {@code java.util.regex} spells differently.
 * The ingest ports in this package freeze live.js behaviour, so they must agree with it
 * on what counts as whitespace.
 */
final class JsRegex {

    /**
     * What JS {@code \s} matches: the WhiteSpace and LineTerminator productions. Java's
     * {@code \s} is ASCII only, which would miss U+00A0, U+FEFF and the Unicode spaces.
     */
    static final String WHITESPACE =
            "[\\t\\n\\x{000B}\\f\\r \\x{00A0}\\x{1680}\\x{2000}-\\x{200A}\\x{2028}\\x{2029}\\x{202F}\\x{205F}\\x{3000}\\x{FEFF}]";

    private JsRegex() {
    }

    /** JS {@code String.prototype.trim}, which strips {@link #WHITESPACE} (Java's {@code strip} differs). */
    static String trim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && isWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isWhitespace(char c) {
        return c == '\t' || c == '\n' || c == 0x0B || c == '\f' || c == '\r' || c == ' ' || c == 0xA0
                || c == 0x1680 || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F
                || c == 0x205F || c == 0x3000 || c == 0xFEFF;
    }
}
