package design.seekfolio.ingest;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import design.seekfolio.jobs.PayPeriod;

/**
 * The one table of what pay a posting can plausibly state, per currency and period.
 * Both ends of a range must fall inside it. It is what lets the parser refuse a
 * funding round ("$50,000,000 - $100,000,000") or an hourly figure labelled yearly
 * instead of guessing. Any ISO 4217 currency is supported and shown as stated, never converted;
 * only USD, CAD, AUD, GBP, EUR and INR have tuned rows ({@link #BOUNDS}), the rest use the
 * generic rule in {@link #plausible}.
 */
final class PayPlausibility {

    /** Inclusive bounds for one amount. */
    private record Bounds(long min, long max) {
    }

    private record Row(Bounds hour, Bounds day, Bounds week, Bounds month, Bounds year) {
        Bounds of(PayPeriod period) {
            return switch (period) {
                case HOUR -> hour;
                case DAY -> day;
                case WEEK -> week;
                case MONTH -> month;
                case YEAR -> year;
            };
        }
    }

    private static Bounds b(long min, long max) {
        return new Bounds(min, max);
    }

    private static final Row DOLLARS = new Row(b(7, 1_000), b(80, 8_000), b(400, 40_000),
            b(1_500, 200_000), b(30_000, 2_000_000));
    private static final Row POUNDS_EUROS = new Row(b(7, 800), b(60, 6_000), b(400, 30_000),
            b(1_500, 150_000), b(20_000, 1_500_000));
    private static final Row RUPEES = new Row(b(60, 40_000), b(500, 300_000), b(3_000, 1_500_000),
            b(12_000, 8_000_000), b(150_000, 100_000_000));

    /** The currencies with a tuned plausibility row. */
    private static final Map<String, Row> BOUNDS = Map.of(
            "USD", DOLLARS,
            "CAD", DOLLARS,
            "AUD", DOLLARS,
            "GBP", POUNDS_EUROS,
            "EUR", POUNDS_EUROS,
            "INR", RUPEES);

    /**
     * Every real ISO 4217 currency the JDK knows. Pseudo-currencies (gold, SDR, "no currency")
     * report no fraction digits and are left out.
     */
    private static final Set<String> ISO = Currency.getAvailableCurrencies().stream()
            .filter(c -> c.getDefaultFractionDigits() >= 0)
            .map(Currency::getCurrencyCode)
            .collect(Collectors.toUnmodifiableSet());

    private static final BigDecimal GENERIC_CEILING = BigDecimal.TEN.pow(12);
    private static final BigDecimal GENERIC_SPREAD = BigDecimal.valueOf(12);
    private static final BigDecimal GENERIC_YEAR_FLOOR = BigDecimal.valueOf(20_000);

    private PayPlausibility() {
    }

    static Set<String> isoCodes() {
        return ISO;
    }

    /** Any real ISO 4217 currency: pay is shown as stated, never converted. */
    static boolean supported(String currency) {
        return BOUNDS.containsKey(currency) || ISO.contains(currency);
    }

    /**
     * True when the currency is supported, {@code max >= min}, and both amounts are plausible.
     * A currency with a tuned row is held to that row's bounds for the period. Any other currency
     * has no table, and magnitudes differ by orders of magnitude (yen, dong, francs), so the only
     * checks are the ones that hold everywhere: positive amounts, below 10^12, and a range no
     * wider than twelve times its minimum (which refuses "10,000 - 500,000", two numbers that
     * are not one pay range). The period never changes that.
     */
    static boolean plausible(String currency, PayPeriod period, BigDecimal min, BigDecimal max) {
        Row row = BOUNDS.get(currency);
        if (max.compareTo(min) < 0) {
            return false;
        }
        if (row == null) {
            return ISO.contains(currency) && genericRange(min, max);
        }
        Bounds bounds = row.of(period);
        return inside(bounds, min) && inside(bounds, max);
    }

    /**
     * Whether a range with no period word may be read as a year. A tuned currency uses its YEAR
     * bounds. HEURISTIC for the rest: without a table the only sign of a yearly figure is size,
     * so a minimum of at least 20,000 is taken as a year and anything smaller is not pay we can
     * label (it may be an hourly or monthly figure). Written periods ignore this rule.
     */
    static boolean canBeYear(String currency, BigDecimal min, BigDecimal max) {
        if (BOUNDS.containsKey(currency)) {
            return plausible(currency, PayPeriod.YEAR, min, max);
        }
        return min.compareTo(GENERIC_YEAR_FLOOR) >= 0 && plausible(currency, PayPeriod.YEAR, min, max);
    }

    private static boolean genericRange(BigDecimal min, BigDecimal max) {
        return min.signum() > 0 && max.compareTo(GENERIC_CEILING) < 0
                && max.compareTo(min.multiply(GENERIC_SPREAD)) <= 0;
    }

    /** The largest amount the salary columns can hold with room to spare (numeric(14,2) holds 12 integer digits). */
    private static final BigDecimal HARD_CEILING = BigDecimal.TEN.pow(12);

    /**
     * Whether a salary a source stated in a structured field may be stored: database-safe
     * (non-negative, below 10^12, ordered), a supported currency, and plausible for its
     * period by the same table the text parser uses.
     */
    static boolean validStated(design.seekfolio.jobs.Salary salary) {
        BigDecimal min = salary.min();
        BigDecimal max = salary.max();
        return min.signum() >= 0 && max.compareTo(HARD_CEILING) < 0
                && plausible(salary.currency(), salary.period(), min, max);
    }

    private static boolean inside(Bounds bounds, BigDecimal amount) {
        return amount.compareTo(BigDecimal.valueOf(bounds.min())) >= 0
                && amount.compareTo(BigDecimal.valueOf(bounds.max())) <= 0;
    }
}
