package design.seekfolio.ingest;

import java.math.BigDecimal;

import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Interval strings are the ones present in the recorded Lever payloads; anything else is not guessed. */
class StructuredPayTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void mapsTheRecordedLeverIntervals() {
        assertThat(StructuredPay.lever("USD", "per-year-salary", d("120000"), d("150000")))
                .contains(Salary.of(120_000, 150_000, "USD", PayPeriod.YEAR));
        assertThat(StructuredPay.lever("USD", "per-hour", d("45"), d("60")))
                .contains(Salary.of(45, 60, "USD", PayPeriod.HOUR));
    }

    @Test
    void honoursASupportedNonUsdCurrency() {
        assertThat(StructuredPay.lever("gbp", "per-year-salary", d("90000"), d("110000")))
                .contains(Salary.of(90_000, 110_000, "GBP", PayPeriod.YEAR));
    }

    @Test
    void anUnmappedIntervalIsEmptyNotAGuess() {
        assertThat(StructuredPay.lever("USD", "per-month-salary", d("5000"), d("6000"))).isEmpty();
        assertThat(StructuredPay.lever("USD", null, d("120000"), d("150000"))).isEmpty();
    }

    @Test
    void anUnsupportedCurrencyIsEmpty() {
        assertThat(StructuredPay.lever("ZZZ", "per-year-salary", d("120000"), d("150000"))).isEmpty();
        assertThat(StructuredPay.lever(null, "per-year-salary", d("120000"), d("150000"))).isEmpty();
    }

    @Test
    void anImplausibleAmountIsEmpty() {
        assertThat(StructuredPay.lever("USD", "per-hour", d("45000"), d("60000"))).isEmpty();
        assertThat(StructuredPay.lever("USD", "per-year-salary", d("200000"), d("100000"))).isEmpty();
    }
}
