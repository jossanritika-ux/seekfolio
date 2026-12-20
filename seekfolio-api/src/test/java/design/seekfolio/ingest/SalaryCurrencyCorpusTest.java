package design.seekfolio.ingest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pay is shown in whatever currency the posting states, never converted. Recognising a
 * currency is therefore the whole feature, and a wrong recognition shows wrong pay as fact:
 * this corpus was written before the rules. Expected "-" means no pay. Format:
 * "CUR PERIOD min max".
 */
class SalaryCurrencyCorpusTest {

    private static Arguments c(String text, String country, String expected) {
        return Arguments.of(text, country, expected);
    }

    static Stream<Arguments> corpus() {
        return Stream.of(
                // explicit ISO codes, before and after
                c("CHF 120,000 – 150,000", null, "CHF UNSPECIFIED 120000 150000"),
                c("120,000 - 150,000 CHF", null, "CHF UNSPECIFIED 120000 150000"),
                c("SGD 8,000 - 10,000 per month", null, "SGD MONTH 8000 10000"),
                c("SGD 8,000 - 10,000", null, "SGD UNSPECIFIED 8000 10000"),
                c("JPY 6,000,000 - 9,000,000", null, "JPY UNSPECIFIED 6000000 9000000"),
                c("NZD $100,000 - $130,000", null, "NZD UNSPECIFIED 100000 130000"),
                c("$100,000 - $130,000 NZD", null, "NZD UNSPECIFIED 100000 130000"),
                c("SEK 55,000 - 70,000 per month", null, "SEK MONTH 55000 70000"),
                c("HKD 40,000 - 60,000 per month", null, "HKD MONTH 40000 60000"),
                c("MXN 50,000 - 70,000 per month", null, "MXN MONTH 50000 70000"),
                c("BRL 8,000 - 12,000 per month", null, "BRL MONTH 8000 12000"),
                c("PLN 15,000 - 20,000 per month", null, "PLN MONTH 15000 20000"),
                c("ZAR 40,000 - 60,000 per month", null, "ZAR MONTH 40000 60000"),
                c("AED 20,000 - 30,000 per month", null, "AED MONTH 20000 30000"),
                c("20,000 - 30,000 AED", null, "AED UNSPECIFIED 20000 30000"),
                c("COP 8,000,000 - 12,000,000 per month", null, "COP MONTH 8000000 12000000"),
                c("TWD 80,000 - 100,000 per month", null, "TWD MONTH 80000 100000"),
                c("SAR 15,000 - 25,000 per month", null, "SAR MONTH 15000 25000"),
                c("EGP 20,000 - 30,000 per month", null, "EGP MONTH 20000 30000"),
                c("NOK 600,000 - 800,000", null, "NOK UNSPECIFIED 600000 800000"),
                c("DKK 40,000 - 60,000 per month", null, "DKK MONTH 40000 60000"),
                c("SGD 120,000 - 150,000", null, "SGD UNSPECIFIED 120000 150000"),
                c("20,000 - 30,000 CHF per year", null, "CHF YEAR 20000 30000"),
                c("$100,000 - $130,000 JPY", null, "JPY UNSPECIFIED 100000 130000"),
                c("SGD S$8,000 - S$10,000 per month", null, "SGD MONTH 8000 10000"),
                c("Salary range: CAD 100,000 - 120,000 and USD 100,000 - 120,000", null, "CAD YEAR 100000 120000"),
                // English words that are also currency codes are not evidence
                c("$100,000 - $150,000 ALL levels", null, "USD YEAR 100000 150000"),
                c("$90,000 - $110,000 TOP talent", null, "USD YEAR 90000 110000"),
                c("TRY 50,000 - 60,000 per month", null, "TRY MONTH 50000 60000"),
                c("PEN 5,000 - 7,000 per month", null, "PEN MONTH 5000 7000"),
                c("ALL 100,000 - 120,000", null, "-"),
                c("MAD 20,000 - 30,000 per month", null, "MAD MONTH 20000 30000"),
                // case: the six tuned codes keep their case-insensitive reading, other codes need upper case
                c("chf 120,000 - 150,000", null, "-"),
                c("usd 100,000 - 120,000", null, "USD YEAR 100000 120000"),
                // unambiguous symbols
                c("S$8,000 - S$10,000 per month", null, "SGD MONTH 8000 10000"),
                c("R$ 8,000 - R$ 12,000 per month", null, "BRL MONTH 8000 12000"),
                c("MX$50,000 - MX$70,000 per month", null, "MXN MONTH 50000 70000"),
                c("NZ$100,000 - NZ$130,000", null, "NZD UNSPECIFIED 100000 130000"),
                c("HK$40,000 - HK$60,000 per month", null, "HKD MONTH 40000 60000"),
                c("15,000 - 20,000 zł per month", null, "PLN MONTH 15000 20000"),
                c("80,000 - 100,000 Kč per month", null, "CZK MONTH 80000 100000"),
                c("₩50,000,000 - ₩70,000,000", null, "KRW UNSPECIFIED 50000000 70000000"),
                c("₪25,000 - ₪35,000 per month", null, "ILS MONTH 25000 35000"),
                c("₺80,000 - ₺120,000 per month", null, "TRY MONTH 80000 120000"),
                c("₫20,000,000 - ₫30,000,000 per month", null, "VND MONTH 20000000 30000000"),
                c("฿50,000 - ฿80,000 per month", null, "THB MONTH 50000 80000"),
                c("₱30,000 - ₱45,000 per month", null, "PHP MONTH 30000 45000"),
                c("₦400,000 - ₦600,000 per month", null, "NGN MONTH 400000 600000"),
                c("₴40,000 - ₴60,000 per month", null, "UAH MONTH 40000 60000"),
                // ambiguous symbols need a country
                c("¥6,000,000 - ¥9,000,000", null, "-"),
                c("¥6,000,000 - ¥9,000,000", "JP", "JPY UNSPECIFIED 6000000 9000000"),
                c("¥300,000 - ¥500,000", "CN", "CNY UNSPECIFIED 300000 500000"),
                c("¥300,000 - ¥500,000", "US", "-"),
                c("kr 55,000 - 70,000 per month", null, "-"),
                c("kr 55,000 - 70,000 per month", "SE", "SEK MONTH 55000 70000"),
                c("55,000 - 70,000 kr per month", "NO", "NOK MONTH 55000 70000"),
                c("55,000 - 70,000 kr per month", "DK", "DKK MONTH 55000 70000"),
                c("55,000 - 70,000 kr per month", "US", "-"),
                c("JPY ¥6,000,000 - ¥9,000,000", null, "JPY UNSPECIFIED 6000000 9000000"),
                c("CHF ¥6,000,000 - ¥9,000,000", "JP", "-"),
                c("SGD 8,000 - 10,000 monthly", null, "SGD MONTH 8000 10000"),
                c("SEK 55,000 - 70,000 monthly", null, "SEK MONTH 55000 70000"),
                // the bare dollar sign keeps its two country readings and nothing more
                c("$120,000 - $150,000", "NZ", "USD YEAR 120000 150000"),
                c("$120,000 - $150,000", "SG", "USD YEAR 120000 150000"),
                c("$120,000 - $150,000", "CA", "CAD YEAR 120000 150000"),
                // conflicts and implausible ranges
                c("CHF 120,000 - 150,000 EUR", null, "-"),
                c("NZD 100,000 - 130,000 CAD", null, "-"),
                c("S$8,000 - 10,000 CAD per month", null, "-"),
                c("CHF 10,000 - 500,000", null, "-"),
                c("SGD 0 - 100,000", null, "-"),
                c("SGD 0 - 0 per month", null, "-"),
                c("JPY 1,000,000,000,000 - 2,000,000,000,000", null, "-"),
                c("SGD 100,000 - 150,000 bonus", null, "-"),
                c("CHF 150,000 - 120,000", null, "-"),
                c("SEK 55,000 - 70,000", null, "SEK UNSPECIFIED 55000 70000"),
                c("CHF 120,000 - 150,000", null, "CHF UNSPECIFIED 120000 150000"),
                c("SGD 20,000 - 25,000 hourly", null, "SGD HOUR 20000 25000"),
                c("VND 20,000,000 - 30,000,000 monthly", null, "VND MONTH 20000000 30000000"),
                c("NGN 500,000 - 700,000 weekly", null, "NGN WEEK 500000 700000"),
                // words and tech tokens that are ISO codes are not currencies (review MF-1)
                c("Salary $120,000 - $160,000 PHP developers", null, "USD YEAR 120000 160000"),
                c("$150,000 - $200,000 AMD is an equal opportunity employer", null, "USD YEAR 150000 200000"),
                c("$100,000 - $150,000 ATS friendly", null, "USD YEAR 100000 150000"),
                c("$120,000 - $150,000 ESP", null, "USD YEAR 120000 150000"),
                c("$80,000 - $100,000 LTL freight", null, "USD YEAR 80000 100000"),
                c("$100,000 - $120,000 PTE LTD", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 SAR team", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 USS Enterprise", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 SIT", null, "USD YEAR 100000 120000"),
                c("$100,000 - $150,000 COP out of pocket", null, "USD YEAR 100000 150000"),
                c("$100,000 - $120,000 CUP", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 ARS Technica", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 RON", null, "-"),
                c("$100,000 - $120,000 SDG goals", null, "USD YEAR 100000 120000"),
                c("BOB $100,000 - $120,000 per year", null, "USD YEAR 100000 120000"),
                c("Join AMD $150,000 - $200,000", null, "USD YEAR 150000 200000"),
                c("Join ATS $150,000 - $200,000", null, "USD YEAR 150000 200000"),
                c("Senior PHP 150,000 - 200,000", null, "-"),
                c("DEM 100,000 - 150,000", null, "-"),
                c("Salary: PHP 50,000 - 70,000 per month", null, "PHP MONTH 50000 70000"),
                c("PHP 50,000 - 70,000 per month", null, "PHP MONTH 50000 70000"),
                c("50,000 - 70,000 PHP per month", null, "PHP MONTH 50000 70000"),
                c("150,000 PHP - 200,000 PHP", null, "PHP UNSPECIFIED 150000 200000"),
                c("Pay PHP 50,000 - 70,000 per month", null, "-"),
                c("PHP $50,000 - $70,000 per month", null, "USD MONTH 50000 70000"),
                c("$50,000 - $70,000 PHP per month", null, "-"),
                c("120,000 - 150,000 ARS developers", null, "-"),
                c("120,000 - 150,000 COP", null, "COP UNSPECIFIED 120000 150000"),
                c("COP 8,000,000 - 9,000,000 and CAD 90,000 - 100,000", null, "COP UNSPECIFIED 8000000 9000000"),
                // letter signs never read inside a code (review MF-2)
                c("RSD 1,000,000 - 1,500,000", null, "RSD UNSPECIFIED 1000000 1500000"),
                c("1,000,000 - 1,500,000 RSD", null, "RSD UNSPECIFIED 1000000 1500000"),
                c("RSD 150,000 - 200,000 per month", null, "RSD MONTH 150000 200000"),
                c("KRW 50,000,000 - 70,000,000", null, "KRW UNSPECIFIED 50000000 70000000"),
                c("50,000,000 - 70,000,000 KRW per year", null, "KRW YEAR 50000000 70000000"),
                c("KRW 50,000,000 - 70,000,000", "KR", "KRW UNSPECIFIED 50000000 70000000"),
                c("Rs. 50,000 - 80,000 per month", null, "INR MONTH 50000 80000"),
                c("Rs 18,00,000 - 25,00,000", null, "INR YEAR 1800000 2500000"),
                c("kr 55,000 - 70,000", null, "-"),
                c("kr. 55,000 - 70,000 per month", "NO", "NOK MONTH 55000 70000"),
                // an attached code may be wrapped, and a stated code anywhere beats the country (MF-4)
                c("$100,000 - $120,000 (USD)", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (USD)", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000, USD", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 USD", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (CAD)", null, "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 per year (SGD)", null, "USD YEAR 100000 120000"),
                c("Pay: $100,000 - $120,000 per year. All amounts in USD.", "CA", "USD YEAR 100000 120000"),
                c("Pay: $100,000 - $120,000 per year. Bonus paid in EUR.", "AU", "USD YEAR 100000 120000"),
                c("Pay: $100,000 - $120,000 per year. Paid in CAD.", "CA", "CAD YEAR 100000 120000"),
                c("Pay: $100,000 - $120,000. US$ bonus", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000", "CA", "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000", "AU", "AUD YEAR 100000 120000"),
                // currency named in words or as US beside the range (fix round 2)
                c("$100,000 - $120,000 in US dollars", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 in US dollars", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 in US dollars", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (US)", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (US)", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (US)", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 US", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 US", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 US", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (U.S.)", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (U.S.)", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (U.S.)", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 U.S.", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 U.S.", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 U.S.", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 in U.S. dollars", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 in U.S. dollars", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 in U.S. dollars", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 US dollars", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 US dollars", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 US dollars", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (US dollars)", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (US dollars)", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (US dollars)", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 United States dollars", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 United States dollars", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 United States dollars", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 in USD", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 in USD", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 in USD", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (usd)", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (usd)", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (usd)", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (Usd)", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (Usd)", "AU", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 (Usd)", null, "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 in Canadian dollars", "CA", "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 in Canadian dollars", "AU", "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 in Canadian dollars", null, "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 (Canadian dollars)", "CA", "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 (Canadian dollars)", "AU", "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 (Canadian dollars)", null, "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 Canadian dollars", "CA", "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 Canadian dollars", "AU", "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 Canadian dollars", null, "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 in Australian dollars", "CA", "AUD YEAR 100000 120000"),
                c("$100,000 - $120,000 in Australian dollars", "AU", "AUD YEAR 100000 120000"),
                c("$100,000 - $120,000 in Australian dollars", null, "AUD YEAR 100000 120000"),
                c("$100,000 - $120,000 (Australian dollars)", "CA", "AUD YEAR 100000 120000"),
                c("$100,000 - $120,000 (Australian dollars)", "AU", "AUD YEAR 100000 120000"),
                c("$100,000 - $120,000 (Australian dollars)", null, "AUD YEAR 100000 120000"),
                c("Pay: $100,000 - $120,000 per year. Salaries are in US dollars.", "CA", "USD YEAR 100000 120000"),
                c("Pay: $100,000 - $120,000 per year. Figures in U.S. dollars.", "AU", "USD YEAR 100000 120000"),
                c("Pay: $100,000 - $120,000 per year. Amounts in usd.", "CA", "USD YEAR 100000 120000"),
                c("Pay: $100,000 - $120,000 per year. Canadian dollars apply.", "CA", "CAD YEAR 100000 120000"),
                c("Pay: $100,000 - $120,000 per year. Australian dollars apply.", "AU", "AUD YEAR 100000 120000"),
                c("Pay: $100,000 - $120,000 per year. Australian dollars apply.", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 US-based", "CA", "CAD YEAR 100000 120000"),
                c("$100,000 - $120,000 US citizens only", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 in US dollars per year", "CA", "USD YEAR 100000 120000"),
                c("$100,000 - $120,000 CAD (US)", null, "CAD YEAR 100000 120000"),
                c("£100,000 - £120,000 in United States dollars", null, "-"),
                c("£100,000 - £120,000 in Canadian dollars", null, "-"),
                // unchanged from before
                c("$100,000 - $150,000", null, "USD YEAR 100000 150000"),
                c("£90,000 - £110,000", null, "GBP YEAR 90000 110000"),
                c("€70k - €90k per year", null, "EUR YEAR 70000 90000"),
                c("₹18 – 25 LPA", null, "INR YEAR 1800000 2500000"),
                c("$45 - $60 per hour", "CA", "CAD HOUR 45 60"));
    }

    @ParameterizedTest(name = "{0} [{1}] -> {2}")
    @MethodSource("corpus")
    void readsTheCurrencyAsStatedOrNothing(String text, String country, String expected) {
        Optional<Salary> got = SalaryParser.fromText(text, country);
        assertThat(got.map(SalaryCurrencyCorpusTest::render).orElse("-")).as(text).isEqualTo(expected);
    }

    private static String render(Salary s) {
        return s.currency() + " " + s.period() + " " + plain(s.min()) + " " + plain(s.max());
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    @Test
    void theCorpusHasAtLeastSixtyStrings() {
        List<Arguments> all = corpus().toList();
        assertThat(all.size()).isGreaterThanOrEqualTo(60);
    }
}
