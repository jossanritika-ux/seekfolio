package design.seekfolio.ingest;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;

/**
 * Finds a stated pay range in posting text, with its currency and period. It never
 * guesses: when the currency or the period cannot be established by the rules below,
 * or the amounts are not plausible for them ({@link PayPlausibility}), the range is
 * skipped.
 *
 * <p>With several ranges in the text, the first plausible one wins.
 *
 * <p>Currency: a bare {@code $} is USD unless something stronger names another currency
 * (a code or prefixed symbol within 12 characters of the range, or an Indian unit such as
 * lakh). Two different pieces of strong evidence, an unsupported currency marker, or
 * no evidence at all, skip the range.
 *
 * <p>Period: the nearest period word after the range (30 characters), else "hourly" or
 * "annual salary" before it. With no period word the range is yearly only if both
 * amounts are plausible for a year, which is what live.js did for "$150,000 - $180,000".
 * Magnitude is never used to infer hourly or monthly pay.
 */
final class SalaryParser {

    private static final int CURRENCY_WINDOW = 12;
    private static final int PERIOD_WINDOW = 30;

    private static final String WS = JsRegex.WHITESPACE;
    private static final String PREFIX =
            "(?:US\\$|CA\\$|AU\\$|C\\$|A\\$|\\$|£|€|₹|¥|CHF|Rs\\.?|USD|CAD|AUD|GBP|EUR|INR)";
    private static final String NUMBER = "(?:\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?)";
    private static final String UNIT = "(?:" + WS + "?(?:lakhs?|lacs?|lpa|crores?|cr)\\b|(?:mm|[kKmM])\\b)";
    private static final String CODE = "(?:USD|CAD|AUD|GBP|EUR|INR)";

    private static final Pattern RANGE = Pattern.compile(
            "(?<![\\d.,])(?:" + PREFIX + ")?" + WS + "?(?<n1>" + NUMBER + ")(?<u1>" + UNIT + ")?"
                    + "(?:" + WS + "?" + CODE + "\\b)?" + WS + "*(?:-|–|—|\\bto\\b)" + WS + "*"
                    + "(?:" + PREFIX + ")?" + WS + "?(?<n2>" + NUMBER + ")(?<u2>" + UNIT + ")?(?!\\d)",
            Pattern.CASE_INSENSITIVE);

    /** Currency evidence inside the window; group 1 is a prefixed symbol, group 2 a code. */
    private static final Pattern EVIDENCE = Pattern.compile(
            "(?<![A-Za-z])(US\\$|CA\\$|AU\\$|C\\$|A\\$|£|€|₹|Rs\\b\\.?)|(?<![A-Za-z])(" + CODE + ")\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BARE_DOLLAR = Pattern.compile("(?<![A-Za-z])\\$");
    private static final Pattern UNSUPPORTED = Pattern.compile(
            "¥|\\b(?:CHF|JPY|CNY|SEK|NOK|DKK|NZD|SGD|HKD|MXN|BRL|ZAR|AED|PLN|ILS)\\b|(?i:\\bkr\\b)");
    private static final Pattern INDIAN_UNIT = Pattern.compile("lakhs?|lacs?|lpa|crores?|cr", Pattern.CASE_INSENSITIVE);

    private static final Map<String, String> SYMBOLS = Map.of(
            "US$", "USD", "CA$", "CAD", "C$", "CAD", "AU$", "AUD", "A$", "AUD",
            "£", "GBP", "€", "EUR", "₹", "INR", "RS", "INR", "RS.", "INR");

    private static final Map<PayPeriod, Pattern> PERIOD_WORDS = new EnumMap<>(PayPeriod.class);

    static {
        period(PayPeriod.HOUR, "/" + WS + "?(?:hr|hour)\\b|per" + WS + "+hour\\b|an" + WS + "+hour\\b|\\bhourly\\b|\\bp\\.h\\.");
        period(PayPeriod.DAY, "/" + WS + "?day\\b|per" + WS + "+day\\b|\\bdaily\\b|\\ba" + WS + "+day\\b");
        period(PayPeriod.WEEK, "/" + WS + "?(?:wk|week)\\b|per" + WS + "+week\\b|\\bweekly\\b|\\ba" + WS + "+week\\b");
        period(PayPeriod.MONTH, "/" + WS + "?(?:mo|month)\\b|per" + WS + "+month\\b|\\bmonthly\\b|\\ba" + WS + "+month\\b|\\bp\\.m\\.");
        period(PayPeriod.YEAR, "/" + WS + "?(?:yr|year)\\b|per" + WS + "+year\\b|per" + WS + "+annum\\b|\\bp\\.a\\.|\\bannual(?:ly)?\\b|\\ba"
                + WS + "+year\\b|\\byearly\\b|\\bLPA\\b");
    }

    private static void period(PayPeriod period, String regex) {
        PERIOD_WORDS.put(period, Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
    }

    private SalaryParser() {
    }

    /** The first plausible range in the text, or empty. */
    static Optional<Salary> fromText(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher m = RANGE.matcher(text);
        while (m.find()) {
            Optional<Salary> salary = interpret(text, m);
            if (salary.isPresent()) {
                return salary;
            }
        }
        return Optional.empty();
    }

    private static Optional<Salary> interpret(String text, Matcher m) {
        String u1 = m.group("u1");
        String u2 = m.group("u2");
        // A unit written once ("18 - 25 LPA", "$150-180k") applies to both amounts.
        String unit1 = u1 != null ? u1 : u2;
        BigDecimal min = amount(m.group("n1"), unit1);
        BigDecimal max = amount(m.group("n2"), u2);

        String window = text.substring(Math.max(0, m.start() - CURRENCY_WINDOW),
                Math.min(text.length(), m.end() + CURRENCY_WINDOW));
        boolean indian = (u1 != null && INDIAN_UNIT.matcher(u1.strip()).matches())
                || (u2 != null && INDIAN_UNIT.matcher(u2.strip()).matches());
        Optional<String> currency = currency(window, indian);
        if (currency.isEmpty()) {
            return Optional.empty();
        }

        Optional<PayPeriod> period = period(text, m, u1, u2);
        if (period.isPresent()) {
            return PayPlausibility.plausible(currency.get(), period.get(), min, max)
                    ? Optional.of(new Salary(min, max, currency.get(), period.get())) : Optional.empty();
        }
        return PayPlausibility.plausible(currency.get(), PayPeriod.YEAR, min, max)
                ? Optional.of(new Salary(min, max, currency.get(), PayPeriod.YEAR)) : Optional.empty();
    }

    private static BigDecimal amount(String digits, String unit) {
        BigDecimal value = new BigDecimal(digits.replace(",", ""));
        if (unit == null) {
            return value;
        }
        return value.multiply(switch (unit.strip().toLowerCase(Locale.ROOT)) {
            case "k" -> BigDecimal.valueOf(1_000);
            case "m", "mm" -> BigDecimal.valueOf(1_000_000);
            case "lakh", "lakhs", "lac", "lacs", "lpa" -> BigDecimal.valueOf(100_000);
            case "crore", "crores", "cr" -> BigDecimal.valueOf(10_000_000);
            default -> BigDecimal.ONE;
        });
    }

    private static Optional<String> currency(String window, boolean indianUnit) {
        if (UNSUPPORTED.matcher(window).find()) {
            return Optional.empty();
        }
        Set<String> strong = new LinkedHashSet<>();
        Matcher e = EVIDENCE.matcher(window);
        while (e.find()) {
            strong.add(e.group(1) != null
                    ? SYMBOLS.get(e.group(1).toUpperCase(Locale.ROOT))
                    : e.group(2).toUpperCase(Locale.ROOT));
        }
        if (indianUnit) {
            strong.add("INR");
        }
        if (strong.size() > 1) {
            return Optional.empty();
        }
        if (strong.size() == 1) {
            // An Indian unit beside a bare dollar sign names no currency we can trust.
            if (indianUnit && BARE_DOLLAR.matcher(window).find()) {
                return Optional.empty();
            }
            return strong.stream().findFirst().filter(PayPlausibility::supported);
        }
        return BARE_DOLLAR.matcher(window).find() ? Optional.of("USD") : Optional.empty();
    }

    private static Optional<PayPeriod> period(String text, Matcher m, String u1, String u2) {
        if ((u1 != null && u1.strip().equalsIgnoreCase("lpa")) || (u2 != null && u2.strip().equalsIgnoreCase("lpa"))) {
            return Optional.of(PayPeriod.YEAR);
        }
        String after = text.substring(m.end(), Math.min(text.length(), m.end() + PERIOD_WINDOW));
        PayPeriod nearest = null;
        int nearestAt = Integer.MAX_VALUE;
        for (Map.Entry<PayPeriod, Pattern> entry : PERIOD_WORDS.entrySet()) {
            Matcher w = entry.getValue().matcher(after);
            if (w.find() && w.start() < nearestAt) {
                nearest = entry.getKey();
                nearestAt = w.start();
            }
        }
        if (nearest != null) {
            return Optional.of(nearest);
        }
        String before = text.substring(Math.max(0, m.start() - PERIOD_WINDOW), m.start());
        if (Pattern.compile("\\bhourly\\b", Pattern.CASE_INSENSITIVE).matcher(before).find()) {
            return Optional.of(PayPeriod.HOUR);
        }
        if (Pattern.compile("\\bannual" + WS + "+salary\\b", Pattern.CASE_INSENSITIVE).matcher(before).find()) {
            return Optional.of(PayPeriod.YEAR);
        }
        return Optional.empty();
    }
}
