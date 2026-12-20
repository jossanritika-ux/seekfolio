package design.seekfolio.ingest;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;

/**
 * Pay a source states in a structured field rather than in text. Same rule as the text
 * parser: never guess. A currency we do not support, an interval we cannot map with
 * confidence, or an implausible amount gives empty, and the caller falls back to the text.
 */
public final class StructuredPay {

    /**
     * Lever's {@code salaryRange.interval} values seen in the recorded payloads
     * (fixtures lever-edge-usd-salary-range, -nonusd-pay, -hourly-pay). Other values Lever may
     * send are unverified, so they are deliberately absent: add one only once seen in a payload.
     */
    private static final Map<String, PayPeriod> LEVER_INTERVALS = Map.of(
            "per-year-salary", PayPeriod.YEAR,
            "per-hour", PayPeriod.HOUR);

    private StructuredPay() {
    }

    public static Optional<Salary> lever(String currency, String interval, BigDecimal min, BigDecimal max) {
        PayPeriod period = interval == null ? null : LEVER_INTERVALS.get(interval);
        if (period == null || currency == null || min == null || max == null) {
            return Optional.empty();
        }
        String code = currency.toUpperCase(java.util.Locale.ROOT);
        return PayPlausibility.plausible(code, period, min, max)
                ? Optional.of(new Salary(min, max, code, period)) : Optional.empty();
    }
}
