package design.seekfolio.ingest;

import java.math.BigDecimal;
import java.util.Map;

import design.seekfolio.jobs.PayPeriod;

/**
 * The one table of what pay a posting can plausibly state, per currency and period.
 * Both ends of a range must fall inside it. It is what lets the parser refuse a
 * funding round ("$50,000,000 - $100,000,000") or an hourly figure labelled yearly
 * instead of guessing, and it is the only place a currency becomes "supported":
 * adding one is one entry in {@link #BOUNDS}.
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

    /** The supported currencies, exactly. */
    private static final Map<String, Row> BOUNDS = Map.of(
            "USD", DOLLARS,
            "CAD", DOLLARS,
            "AUD", DOLLARS,
            "GBP", POUNDS_EUROS,
            "EUR", POUNDS_EUROS,
            "INR", RUPEES);

    private PayPlausibility() {
    }

    static boolean supported(String currency) {
        return BOUNDS.containsKey(currency);
    }

    /** True when the currency is supported, {@code max >= min}, and both amounts are inside the period's bounds. */
    static boolean plausible(String currency, PayPeriod period, BigDecimal min, BigDecimal max) {
        Row row = BOUNDS.get(currency);
        if (row == null || max.compareTo(min) < 0) {
            return false;
        }
        Bounds bounds = row.of(period);
        return inside(bounds, min) && inside(bounds, max);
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
