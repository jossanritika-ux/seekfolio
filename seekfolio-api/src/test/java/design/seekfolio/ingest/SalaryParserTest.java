package design.seekfolio.ingest;

import java.math.BigDecimal;
import java.util.Optional;

import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class SalaryParserTest {

    private static Salary pay(String min, String max, String currency, PayPeriod period) {
        return new Salary(new BigDecimal(min), new BigDecimal(max), currency, period);
    }

    private static Optional<Salary> parse(String text) {
        return SalaryParser.fromText(text);
    }

    @Test
    void parsesStatedYearlyUsdRangeAsLiveJsDid() {
        assertThat(parse("Pay: $150,000 - $180,000 a year")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
    }

    @Test
    void acceptsToEnDashEmDashAndUsdSuffix() {
        assertThat(parse("$150,000 to $180,000")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 – $180,000")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 USD — $180,000")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150000-180000")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
    }

    @Test
    void treatsNonAsciiSpaceAsWhitespaceLikeJs() {
        assertThat(parse("$150,000 - $180,000")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
    }

    @Test
    void parsesHourlyRate() {
        assertThat(parse("$45 - $60 per hour")).contains(pay("45", "60", "USD", PayPeriod.HOUR));
    }

    @Test
    void keepsCentsOnHourlyRate() {
        assertThat(parse("$22.50 - $28.75 an hour")).contains(pay("22.50", "28.75", "USD", PayPeriod.HOUR));
    }

    @Test
    void parsesPoundsAndEuros() {
        assertThat(parse("£90,000 – £110,000")).contains(pay("90000", "110000", "GBP", PayPeriod.YEAR));
        assertThat(parse("€70k - €90k per year")).contains(pay("70000", "90000", "EUR", PayPeriod.YEAR));
    }

    @Test
    void anExplicitCodeBeatsABareDollarSign() {
        assertThat(parse("$120,000 – $150,000 CAD")).contains(pay("120000", "150000", "CAD", PayPeriod.YEAR));
    }

    @Test
    void parsesPrefixedDollarSymbols() {
        assertThat(parse("A$140,000 - A$170,000")).contains(pay("140000", "170000", "AUD", PayPeriod.YEAR));
        assertThat(parse("C$100,000 - C$120,000")).contains(pay("100000", "120000", "CAD", PayPeriod.YEAR));
        assertThat(parse("US$100,000 - US$120,000")).contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
    }

    @Test
    void parsesIndianUnitsAndGrouping() {
        assertThat(parse("₹18 – 25 LPA")).contains(pay("1800000", "2500000", "INR", PayPeriod.YEAR));
        assertThat(parse("18 to 25 lakhs per annum")).contains(pay("1800000", "2500000", "INR", PayPeriod.YEAR));
        assertThat(parse("INR 18,00,000 - 25,00,000")).contains(pay("1800000", "2500000", "INR", PayPeriod.YEAR));
        assertThat(parse("Rs. 1.5 - 2 crore per year")).contains(pay("15000000", "20000000", "INR", PayPeriod.YEAR));
    }

    @Test
    void anIndianUnitBesideABareDollarSignIsNotGuessed() {
        assertThat(parse("$18 - 25 LPA")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "$12,000 - $15,000 per month|12000|15000|MONTH",
            "$12,000 - $15,000/mo|12000|15000|MONTH",
            "$1,500 - $2,000 weekly|1500|2000|WEEK",
            "$200 - $300 per day|200|300|DAY",
            "$40 - $55/hr|40|55|HOUR",
            "Hourly: $40 - $55|40|55|HOUR",
            "$150-180k|150000|180000|YEAR",
            "$100,000 - $120,000 per annum|100000|120000|YEAR",
            "$1.2M - $1.5M|1200000|1500000|YEAR"})
    void readsPeriodsAndSuffixes(String text, String min, String max, PayPeriod period) {
        assertThat(parse(text)).contains(pay(min, max, "USD", period));
    }

    @Test
    void theNearestPeriodWordWins() {
        assertThat(parse("$100,000 - $120,000 per year (about $50 per hour)"))
                .contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
    }

    @Test
    void theNearestPeriodWordWinsWhateverTheOrderOfThePeriods() {
        assertThat(parse("$50 - $60 per hour or $104k per year")).contains(pay("50", "60", "USD", PayPeriod.HOUR));
    }

    @Test
    void noPeriodWordAndNotAPlausibleYearIsEmptyAndMagnitudeIsNotUsedToInferHourly() {
        assertThat(parse("$45 - $60")).isEmpty();
        assertThat(parse("$5,000 - $6,000")).isEmpty();
    }

    @Test
    void unsupportedCurrencyIsEmptyNeverAGuess() {
        assertThat(parse("¥5,000,000 - ¥8,000,000")).isEmpty();
        assertThat(parse("CHF 100,000 - 120,000")).isEmpty();
        assertThat(parse("$100,000 - $120,000 CHF")).isEmpty();
    }

    @Test
    void conflictingCurrencyEvidenceIsEmpty() {
        assertThat(parse("C$100,000 - $120,000 USD")).isEmpty();
    }

    @Test
    void aFundingFigureIsAboveTheCeiling() {
        assertThat(parse("$50,000,000 - $100,000,000 in funding")).isEmpty();
    }

    @Test
    void rejectsRangeBelowTheUsdYearFloor() {
        assertThat(parse("$29,000 - $31,000")).isEmpty();
        assertThat(parse("$30,000 - $31,000")).contains(pay("30000", "31000", "USD", PayPeriod.YEAR));
    }

    @Test
    void rejectsRangeWhoseMaximumIsBelowItsMinimum() {
        assertThat(parse("$180,000 - $150,000")).isEmpty();
        assertThat(parse("$60 - $45 per hour")).isEmpty();
    }

    @Test
    void anAmountWithoutAnyCurrencyEvidenceIsEmpty() {
        assertThat(parse("90,000 - 110,000 per year")).isEmpty();
    }

    @Test
    void anImplausibleAmountForTheStatedPeriodIsEmpty() {
        // This used to be read as yearly pay by live.js. A five-figure hourly rate is not pay.
        assertThat(parse("$150,000 – $180,000 per hour")).isEmpty();
        assertThat(parse("$5 - $6 per hour")).isEmpty();
    }

    @Test
    void theFirstPlausibleRangeWins() {
        assertThat(parse("Raised $50,000,000 - $100,000,000 in funding. Pay: $120,000 - $150,000. Bonus $200,000 - $300,000"))
                .contains(pay("120000", "150000", "USD", PayPeriod.YEAR));
    }

    @Test
    void returnsEmptyForNoRangeAndForNull() {
        assertThat(parse("Competitive pay")).isEmpty();
        assertThat(parse("")).isEmpty();
        assertThat(parse(null)).isEmpty();
    }
}
