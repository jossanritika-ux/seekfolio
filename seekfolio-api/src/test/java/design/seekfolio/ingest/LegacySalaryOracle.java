package design.seekfolio.ingest;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TEST-ONLY. The exact port of live.js {@code salaryFromText} that Task 5 shipped
 * (commit 481d588): yearly USD only, {@code min >= 30000 && max >= min}. It is the oracle
 * for {@link SalaryParserLegacyParityTest}: the extended parser may add pay the JS hid, but
 * it must not lose pay the JS showed.
 */
final class LegacySalaryOracle {

    private static final String S = JsRegex.WHITESPACE + "*";
    private static final Pattern RANGE = Pattern.compile(
            "\\$" + JsRegex.WHITESPACE + "?(\\d{2,3}),?(\\d{3})" + S + "(?:USD)?" + S
                    + "(?:-|\u2013|\u2014|to)" + S + "\\$?" + JsRegex.WHITESPACE + "?(\\d{2,3}),?(\\d{3})");

    /** {min, max} when the old regex found a yearly USD range, else empty. */
    static Optional<long[]> fromText(String text) {
        Matcher m = RANGE.matcher(text);
        if (!m.find()) {
            return Optional.empty();
        }
        long min = Long.parseLong(m.group(1) + m.group(2));
        long max = Long.parseLong(m.group(3) + m.group(4));
        return min >= 30_000 && max >= min ? Optional.of(new long[] {min, max}) : Optional.empty();
    }

    private LegacySalaryOracle() {
    }
}
