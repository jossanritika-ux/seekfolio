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
        assertThat(PayPlausibility.supported("ZZZ")).isFalse();
        assertThat(PayPlausibility.supported("XAU")).isFalse(); // gold is not a currency
        assertThat(PayPlausibility.supported("INR")).isTrue();
        assertThat(PayPlausibility.plausible("ZZZ", PayPeriod.YEAR, BigDecimal.valueOf(100_000), BigDecimal.valueOf(120_000))).isFalse();
        assertThat(PayPlausibility.plausible("USD", PayPeriod.YEAR, BigDecimal.valueOf(120_000), BigDecimal.valueOf(100_000))).isFalse();
    }

    @Test
    void anyOtherIsoCurrencyUsesTheGenericRule() {
        assertThat(PayPlausibility.supported("CHF")).isTrue();
        BigDecimal k100 = BigDecimal.valueOf(100_000);
        assertThat(PayPlausibility.plausible("CHF", PayPeriod.YEAR, k100, BigDecimal.valueOf(120_000))).isTrue();
        assertThat(PayPlausibility.plausible("CHF", PayPeriod.HOUR, BigDecimal.valueOf(50), BigDecimal.valueOf(70))).isTrue();
        assertThat(PayPlausibility.plausible("CHF", PayPeriod.YEAR, BigDecimal.ZERO, k100)).isFalse();
        assertThat(PayPlausibility.plausible("CHF", PayPeriod.YEAR, BigDecimal.valueOf(10_000), k100.multiply(BigDecimal.valueOf(5)))).isFalse();
        BigDecimal ten = BigDecimal.valueOf(10_000);
        assertThat(PayPlausibility.plausible("CHF", PayPeriod.YEAR, ten, ten.multiply(BigDecimal.valueOf(12)))).isTrue();
        assertThat(PayPlausibility.plausible("CHF", PayPeriod.YEAR, ten, ten.multiply(BigDecimal.valueOf(12)).add(BigDecimal.ONE))).isFalse();
        BigDecimal ceiling = BigDecimal.TEN.pow(12);
        assertThat(PayPlausibility.plausible("VND", PayPeriod.YEAR, ceiling.subtract(BigDecimal.ONE), ceiling.subtract(BigDecimal.ONE))).isTrue();
        assertThat(PayPlausibility.plausible("VND", PayPeriod.YEAR, ceiling, ceiling)).isFalse();
    }

    @Test
    void onlyTheSixTunedCurrenciesAreTabledAndTheyNeverTakeUnspecified() {
        for (String c : new String[] {"USD", "CAD", "AUD", "GBP", "EUR", "INR"}) {
            assertThat(PayPlausibility.tabled(c)).as(c).isTrue();
            assertThat(PayPlausibility.plausible(c, PayPeriod.UNSPECIFIED, BigDecimal.valueOf(100_000), BigDecimal.valueOf(120_000))).as(c).isFalse();
        }
        assertThat(PayPlausibility.tabled("CHF")).isFalse();
        assertThat(PayPlausibility.plausible("CHF", PayPeriod.UNSPECIFIED, BigDecimal.valueOf(100_000), BigDecimal.valueOf(120_000))).isTrue();
    }
}
