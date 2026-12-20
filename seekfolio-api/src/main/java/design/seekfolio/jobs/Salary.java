package design.seekfolio.jobs;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * A stated pay range.
 *
 * <p>A {@link Job} carries a {@code null} salary when the posting did not state
 * one: the absence is meaningful and is never represented as a zero range. Whether a
 * stated range is plausible, and which currency and period it is in, is decided where
 * source text is turned into a range (normalization); this record is the shape that
 * survived that decision, and it does not re-validate.
 *
 * <p>Amounts are decimals because hourly pay has cents. Both are canonicalised to
 * scale 2 so {@code 22.5} and {@code 22.50} are equal and hash identically.
 *
 * @param min      lower bound of the range
 * @param max      upper bound of the range, never below {@code min}
 * @param currency ISO 4217 code in upper case, e.g. {@code USD}; any ISO currency, shown as the
 *                 posting stated it and never converted
 * @param period   what one amount is paid per
 */
public record Salary(BigDecimal min, BigDecimal max, String currency, PayPeriod period) {

    public Salary {
        Objects.requireNonNull(min, "min");
        Objects.requireNonNull(max, "max");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(period, "period");
        min = min.setScale(2, RoundingMode.HALF_UP);
        max = max.setScale(2, RoundingMode.HALF_UP);
    }

    /** Whole-unit convenience, e.g. {@code Salary.of(150_000, 180_000, "USD", PayPeriod.YEAR)}. */
    public static Salary of(long min, long max, String currency, PayPeriod period) {
        return new Salary(BigDecimal.valueOf(min), BigDecimal.valueOf(max), currency, period);
    }
}
