package design.seekfolio.ingest;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import design.seekfolio.jobs.Salary;

/**
 * Salary only when the posting states a yearly USD range: a port of {@code salaryFromText}
 * in live.js, kept identical so the frontend's behaviour does not change.
 *
 * <p>Non-USD ranges and hourly rates are rejected by the pattern's own shape: it needs a
 * {@code $} and at least five digits per figure. It does not read the words around the
 * range, so "$150,000 - $180,000 per hour" is still taken as yearly pay, exactly as the
 * frontend does. That is known and parked until the owner decides to change visible output.
 */
final class SalaryParser {

    private static final String S = JsRegex.WHITESPACE + "*";
    private static final Pattern RANGE = Pattern.compile(
            "\\$" + JsRegex.WHITESPACE + "?(\\d{2,3}),?(\\d{3})" + S + "(?:USD)?" + S
                    + "(?:-|\u2013|\u2014|to)" + S + "\\$?" + JsRegex.WHITESPACE + "?(\\d{2,3}),?(\\d{3})");

    private static final long FLOOR = 30_000;

    private SalaryParser() {
    }

    static Optional<Salary> fromText(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher m = RANGE.matcher(text);
        if (!m.find()) {
            return Optional.empty();
        }
        long min = Long.parseLong(m.group(1) + m.group(2));
        long max = Long.parseLong(m.group(3) + m.group(4));
        return min >= FLOOR && max >= min ? Optional.of(new Salary(min, max, "USD")) : Optional.empty();
    }
}
