package design.seekfolio.ingest;

import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Values mirror {@code salaryFromText} in live.js. */
class SalaryParserTest {

    @Test
    void parsesStatedYearlyUsdRange() {
        assertThat(SalaryParser.fromText("Pay: $150,000 - $180,000 a year"))
                .contains(new Salary(150_000, 180_000, "USD"));
    }

    @Test
    void acceptsToEnDashEmDashAndOptionalUsdSuffix() {
        assertThat(SalaryParser.fromText("$150,000 to $180,000")).contains(new Salary(150_000, 180_000, "USD"));
        assertThat(SalaryParser.fromText("$150,000 – $180,000")).contains(new Salary(150_000, 180_000, "USD"));
        assertThat(SalaryParser.fromText("$150,000 USD — $180,000")).contains(new Salary(150_000, 180_000, "USD"));
        assertThat(SalaryParser.fromText("$150000-180000")).contains(new Salary(150_000, 180_000, "USD"));
    }

    @Test
    void treatsNonAsciiSpaceAsWhitespaceLikeJs() {
        // JS \s matches U+00A0; java.util.regex \s does not without help.
        assertThat(SalaryParser.fromText("$150,000\u00A0-\u00A0$180,000")).contains(new Salary(150_000, 180_000, "USD"));
    }

    @Test
    void rejectsRangeBelowThirtyThousandFloor() {
        assertThat(SalaryParser.fromText("$29,000 - $31,000")).isEmpty();
        assertThat(SalaryParser.fromText("$30,000 - $31,000")).contains(new Salary(30_000, 31_000, "USD"));
    }

    @Test
    void rejectsRangeWhoseMaximumIsBelowItsMinimum() {
        assertThat(SalaryParser.fromText("$180,000 - $150,000")).isEmpty();
    }

    @Test
    void rejectsNonUsdCurrency() {
        assertThat(SalaryParser.fromText("£90,000 – £110,000")).isEmpty();
        assertThat(SalaryParser.fromText("€90,000 - €110,000")).isEmpty();
    }

    @Test
    void requiresADollarSignAndAtLeastFiveDigitsPerFigure() {
        assertThat(SalaryParser.fromText("90,000 - 110,000 EUR")).isEmpty();
        assertThat(SalaryParser.fromText("€90,000 - 110,000")).isEmpty();
        assertThat(SalaryParser.fromText("$450 - $600")).isEmpty();
    }

    @Test
    void rejectsHourlyRate() {
        assertThat(SalaryParser.fromText("$45 - $60 per hour")).isEmpty();
    }

    @Test
    void returnsEmptyForNoRangeAndForNull() {
        assertThat(SalaryParser.fromText("Competitive pay")).isEmpty();
        assertThat(SalaryParser.fromText("")).isEmpty();
        assertThat(SalaryParser.fromText(null)).isEmpty();
    }

    /**
     * KNOWN AND PARKED, not a feature: live.js reads this as yearly pay, so the
     * port does too. Changing it would change what the UI shows, which needs the
     * owner's decision. If this test is ever flipped, that decision was made.
     */
    @Test
    void stillReadsAnHourlyLabelledDollarRangeOfFiveFiguresAsYearly() {
        assertThat(SalaryParser.fromText("$150,000 – $180,000 per hour"))
                .contains(new Salary(150_000, 180_000, "USD"));
    }
}
