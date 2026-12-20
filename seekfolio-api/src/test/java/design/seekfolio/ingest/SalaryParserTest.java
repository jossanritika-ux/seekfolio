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
    void eachRangeTakesItsOwnCurrencyFromTokensAttachedToIt() {
        assertThat(parse("US: $90,000-$110,000 UK: £80,000-£90,000")).contains(pay("90000", "110000", "USD", PayPeriod.YEAR));
        assertThat(parse("UK: £80,000-£90,000 US: $90,000-$110,000")).contains(pay("80000", "90000", "GBP", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000 (plus £5,000 - £6,000 bonus)")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
    }

    @Test
    void aCodeInAnotherSentenceIsNotEvidence() {
        assertThat(parse("$100,000 - $120,000. CAD/CAM experience required")).contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
        assertThat(parse("$100,000 - $120,000 CAD/CAM experience")).contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
    }

    @Test
    void aRangeWithNoCurrencyOfItsOwnIsEmptyEvenBesideADollarAmount() {
        assertThat(parse("serves 100,000 - 200,000 users at $5/mo")).isEmpty();
        assertThat(parse("Our platform serves 100,000 - 200,000 users at $5/mo")).isEmpty();
    }

    @Test
    void anAdjectiveThatIsNotAdjacentOrNotPlausibleIsIgnored() {
        assertThat(parse("$150,000 - $180,000 plus monthly stipend")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000 daily standups")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000. Weekly 1:1s with your manager")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000\n\nWeekly team lunch")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000 + daily standups")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("Not an hourly role. Salary: $150,000 - $180,000")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("Salary: $150,000 - $180,000, hybrid 3 days a week in office")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
    }

    @Test
    void anAdjacentAdjectiveIsUsedOnlyWhenTheAmountsCannotBeAYear() {
        assertThat(parse("$45 - $60 hourly")).contains(pay("45", "60", "USD", PayPeriod.HOUR));
        assertThat(parse("$1,500 - $2,000 weekly")).contains(pay("1500", "2000", "USD", PayPeriod.WEEK));
        assertThat(parse("$200 - $300 daily")).contains(pay("200", "300", "USD", PayPeriod.DAY));
        assertThat(parse("$5,000 - $7,000 monthly")).contains(pay("5000", "7000", "USD", PayPeriod.MONTH));
        assertThat(parse("$150,000 - $180,000 monthly stipend")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$90,000 - $110,000 monthly bonus")).contains(pay("90000", "110000", "USD", PayPeriod.YEAR));
        assertThat(parse("$50,000 - $60,000 monthly")).contains(pay("50000", "60000", "USD", PayPeriod.YEAR));
    }

    @Test
    void whereAnAdjectiveAndAYearBothFitTheYearWins() {
        // Known ambiguity (INR 200,000 - 300,000 fits a year and a month), resolved toward live.js.
        assertThat(parse("₹200,000 - ₹300,000 monthly")).contains(pay("200000", "300000", "INR", PayPeriod.YEAR));
    }

    @Test
    void aCurrencyCodeBeforeTheSymbolDecidesTheCurrency() {
        assertThat(parse("AUD $100,000 - $120,000")).contains(pay("100000", "120000", "AUD", PayPeriod.YEAR));
        assertThat(parse("CAD $100,000 - $120,000")).contains(pay("100000", "120000", "CAD", PayPeriod.YEAR));
        assertThat(parse("USD $100,000 - $120,000")).contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
        assertThat(parse("USD$100,000 - $120,000")).contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
        assertThat(parse("CAD$100,000 - $120,000")).contains(pay("100000", "120000", "CAD", PayPeriod.YEAR));
        assertThat(parse("GBP £90,000 - £110,000")).contains(pay("90000", "110000", "GBP", PayPeriod.YEAR));
        assertThat(parse("INR ₹1,800,000 - ₹2,500,000")).contains(pay("1800000", "2500000", "INR", PayPeriod.YEAR));
        assertThat(parse("CAD 100,000 - 120,000")).contains(pay("100000", "120000", "CAD", PayPeriod.YEAR));
        assertThat(parse("GBP $90,000 - $110,000")).contains(pay("90000", "110000", "GBP", PayPeriod.YEAR));
    }

    @Test
    void aCodeAndADisagreeingDistinctiveSymbolIsEmpty() {
        assertThat(parse("GBP €90,000 - €110,000")).isEmpty();
        assertThat(parse("USD £90,000 - £110,000")).isEmpty();
        assertThat(parse("AUD C$100,000 - C$120,000")).isEmpty();
    }

    @Test
    void aPeriodWordBeforeTheRangeOrAfterAnotherRangeIsNotEvidence() {
        assertThat(parse("Hourly: $40 - $55")).isEmpty();
        assertThat(parse("$60,000 - $80,000 or $30 - $40 per hour")).contains(pay("60000", "80000", "USD", PayPeriod.YEAR));
    }

    @Test
    void aSentenceEndLineEndOrSemicolonStopsTheSearchForAPeriodWord() {
        assertThat(parse("$150,000 - $180,000. A day in the life")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000\nA day in the life")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000; a day in the life")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
    }

    @Test
    void aCodeInTheNextSentenceOrLineIsNotEvidence() {
        assertThat(parse("$100,000 - $120,000. CAD experience required")).contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
        assertThat(parse("$100,000 - $120,000\nCAD experience required")).contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
    }

    @Test
    void aStrongWordTooFarFromTheRangeIsNotEvidence() {
        assertThat(parse("$150,000 - $180,000 for people who work 3 days a week")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "$40 - $55 p.h.|40|55|HOUR", "$40 - $55 an hour|40|55|HOUR", "$40 - $55/hour|40|55|HOUR",
            "$200 - $300 a day|200|300|DAY", "$200 - $300/day|200|300|DAY",
            "$1,500 - $2,000/wk|1500|2000|WEEK", "$1,500 - $2,000 a week|1500|2000|WEEK", "$1,500 - $2,000/week|1500|2000|WEEK",
            "$5,000 - $6,000 a month|5000|6000|MONTH", "$5,000 - $6,000 p.m.|5000|6000|MONTH", "$5,000 - $6,000/month|5000|6000|MONTH",
            "$100,000 - $120,000 p.a.|100000|120000|YEAR", "$100,000 - $120,000 annually|100000|120000|YEAR",
            "$100,000 - $120,000 yearly|100000|120000|YEAR", "$100,000 - $120,000/yr|100000|120000|YEAR",
            "$100,000 - $120,000/year|100000|120000|YEAR", "$100,000 - $120,000 a year|100000|120000|YEAR",
            "$100,000 - $120,000 annual|100000|120000|YEAR", "$100,000 - $120,000 per year|100000|120000|YEAR"})
    void readsEveryPeriodSynonym(String text, String min, String max, PayPeriod period) {
        assertThat(parse(text)).contains(pay(min, max, "USD", period));
    }

    @Test
    void aCommaColonBracketOrDashBreaksPeriodAdjacency() {
        assertThat(parse("$150,000 - $180,000, 3 days a week")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000 (2 days a week in office)")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000: 3 days a week")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000 - a week of onboarding")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000 hybrid, a day in the office")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
    }

    @Test
    void aCommaDirectlyBeforeThePeriodWordBreaksAdjacency() {
        assertThat(parse("$45 - $60, per hour")).isEmpty();
        assertThat(parse("$2,000 - $3,000: a week")).isEmpty();
    }

    @Test
    void aPeriodWordDirectlyAfterTheRangeStillParses() {
        assertThat(parse("$45 - $60 a week")).isEmpty();
        assertThat(parse("$2,000 - $3,000 a week")).contains(pay("2000", "3000", "USD", PayPeriod.WEEK));
        assertThat(parse("$45 - $60 per hour")).contains(pay("45", "60", "USD", PayPeriod.HOUR));
        assertThat(parse("$45-$60/hr")).contains(pay("45", "60", "USD", PayPeriod.HOUR));
    }

    @Test
    void aCurrencyCodeOrEachGrossNetMayComeBetweenRangeAndPeriod() {
        assertThat(parse("$45 - $60 USD per hour")).contains(pay("45", "60", "USD", PayPeriod.HOUR));
        assertThat(parse("$45 - $60 each hour")).isEmpty();
        assertThat(parse("$100,000 - $120,000 gross per year")).contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
        assertThat(parse("$40 - $50 net per hour")).contains(pay("40", "50", "USD", PayPeriod.HOUR));
        assertThat(parse("$40 - $50 each per hour")).contains(pay("40", "50", "USD", PayPeriod.HOUR));
        assertThat(parse("$40 - $50 sometimes per hour")).isEmpty();
    }

    @Test
    void aRangeFollowedByADenyWordIsNotPayAndTheNextRangeIsTried() {
        assertThat(parse("$100,000 - $200,000 bonus")).isEmpty();
        assertThat(parse("$100,000 - $200,000 equity")).isEmpty();
        assertThat(parse("$1.2M - $1.5M funding")).isEmpty();
        assertThat(parse("$100k - $200k stock options")).isEmpty();
        assertThat(parse("$150,000 - $180,000 base, plus a $20,000 - $40,000 bonus"))
                .contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$100,000 - $200,000 bonus, then $120,000 - $150,000"))
                .contains(pay("120000", "150000", "USD", PayPeriod.YEAR));
    }

    @Test
    void onlyTheImmediatelyFollowingWordIsADenyWord() {
        assertThat(parse("$150,000 - $180,000 base salary and bonus")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
        assertThat(parse("$150,000 - $180,000, bonus eligible")).contains(pay("150000", "180000", "USD", PayPeriod.YEAR));
    }

    @Test
    void aStrongWordForAnImplausiblePeriodIsEmptyEvenWhenAYearWouldFit() {
        assertThat(parse("$150,000 - $180,000 a day")).isEmpty();
    }

    @Test
    void aBareDollarSignTakesItsCurrencyFromTheCountry() {
        String t = "$120,000 - $150,000";
        assertThat(SalaryParser.fromText(t, "CA")).contains(pay("120000", "150000", "CAD", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText(t, "AU")).contains(pay("120000", "150000", "AUD", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText(t, "US")).contains(pay("120000", "150000", "USD", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText(t, null)).contains(pay("120000", "150000", "USD", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText(t, "GB")).contains(pay("120000", "150000", "USD", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText(t, "IN")).contains(pay("120000", "150000", "USD", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText("$45 - $60 per hour", "CA")).contains(pay("45", "60", "CAD", PayPeriod.HOUR));
    }

    @Test
    void explicitCurrencyInTheTextAlwaysBeatsTheCountry() {
        assertThat(SalaryParser.fromText("CAD $120,000 - $150,000", "US")).contains(pay("120000", "150000", "CAD", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText("£90,000 - £110,000", "US")).contains(pay("90000", "110000", "GBP", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText("US$100,000 - US$120,000", "CA")).contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText("$100,000 - $120,000 USD", "AU")).contains(pay("100000", "120000", "USD", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText("A$140,000 - A$170,000", "CA")).contains(pay("140000", "170000", "AUD", PayPeriod.YEAR));
        assertThat(SalaryParser.fromText("C$100,000 - C$120,000", "AU")).contains(pay("100000", "120000", "CAD", PayPeriod.YEAR));
    }

    @Test
    void theCountryNeverInventsACurrencyWhereTheTextHasNone() {
        assertThat(SalaryParser.fromText("18-25", "IN")).isEmpty();
        assertThat(SalaryParser.fromText("120,000 - 150,000 per year", "CA")).isEmpty();
        assertThat(SalaryParser.fromText("$18 - 25 LPA", "IN")).isEmpty();
        assertThat(SalaryParser.fromText("18 - 25 LPA", "IN")).contains(pay("1800000", "2500000", "INR", PayPeriod.YEAR));
    }

    @Test
    void returnsEmptyForNoRangeAndForNull() {
        assertThat(parse("Competitive pay")).isEmpty();
        assertThat(parse("")).isEmpty();
        assertThat(parse(null)).isEmpty();
    }
}
