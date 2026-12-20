package design.seekfolio.ingest;

import java.math.BigDecimal;

import design.seekfolio.jobs.PayPeriod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** The plausibility table, edge by edge: each row's lowest and highest accepted amount, and one step outside. */
class PayPlausibilityTest {

    @ParameterizedTest
    @CsvSource({
            "USD,YEAR,30000,2000000", "CAD,YEAR,30000,2000000", "AUD,YEAR,30000,2000000",
            "GBP,YEAR,20000,1500000", "EUR,YEAR,20000,1500000", "INR,YEAR,150000,100000000",
            "USD,MONTH,1500,200000", "GBP,MONTH,1500,150000", "INR,MONTH,12000,8000000",
            "USD,WEEK,400,40000", "GBP,WEEK,400,30000", "INR,WEEK,3000,1500000",
            "USD,DAY,80,8000", "GBP,DAY,60,6000", "INR,DAY,500,300000",
            "USD,HOUR,7,1000", "GBP,HOUR,7,800", "INR,HOUR,60,40000"})
    void acceptsTheBoundsAndRejectsOneStepOutside(String currency, PayPeriod period, long low, long high) {
        assertThat(PayPlausibility.plausible(currency, period, BigDecimal.valueOf(low), BigDecimal.valueOf(high))).isTrue();
        assertThat(PayPlausibility.plausible(currency, period, BigDecimal.valueOf(low - 1), BigDecimal.valueOf(high))).isFalse();
        assertThat(PayPlausibility.plausible(currency, period, BigDecimal.valueOf(low), BigDecimal.valueOf(high + 1))).isFalse();
    }

    @Test
    void unsupportedCurrencyAndMaxBelowMinAreNotPlausible() {
        assertThat(PayPlausibility.supported("CHF")).isFalse();
        assertThat(PayPlausibility.supported("INR")).isTrue();
        assertThat(PayPlausibility.plausible("CHF", PayPeriod.YEAR, BigDecimal.valueOf(100_000), BigDecimal.valueOf(120_000))).isFalse();
        assertThat(PayPlausibility.plausible("USD", PayPeriod.YEAR, BigDecimal.valueOf(120_000), BigDecimal.valueOf(100_000))).isFalse();
    }
}
