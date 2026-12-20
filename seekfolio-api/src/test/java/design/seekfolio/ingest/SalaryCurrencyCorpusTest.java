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
                c("CHF 120,000 – 150,000", null, "CHF YEAR 120000 150000"),
                c("120,000 - 150,000 CHF", null, "CHF YEAR 120000 150000"),
                c("SGD 8,000 - 10,000 per month", null, "SGD MONTH 8000 10000"),
                c("SGD 8,000 - 10,000", null, "-"),
                c("JPY 6,000,000 - 9,000,000", null, "JPY YEAR 6000000 9000000"),
                c("NZD $100,000 - $130,000", null, "NZD YEAR 100000 130000"),
                c("$100,000 - $130,000 NZD", null, "NZD YEAR 100000 130000"),
                c("SEK 55,000 - 70,000 per month", null, "SEK MONTH 55000 70000"),
                c("HKD 40,000 - 60,000 per month", null, "HKD MONTH 40000 60000"),
                c("MXN 50,000 - 70,000 per month", null, "MXN MONTH 50000 70000"),
                c("BRL 8,000 - 12,000 per month", null, "BRL MONTH 8000 12000"),
                c("PLN 15,000 - 20,000 per month", null, "PLN MONTH 15000 20000"),
                c("ZAR 40,000 - 60,000 per month", null, "ZAR MONTH 40000 60000"),
                c("AED 20,000 - 30,000 per month", null, "AED MONTH 20000 30000"),
                c("20,000 - 30,000 AED", null, "AED YEAR 20000 30000"),
                c("COP 8,000,000 - 12,000,000 per month", null, "COP MONTH 8000000 12000000"),
                c("TWD 80,000 - 100,000 per month", null, "TWD MONTH 80000 100000"),
                c("SAR 15,000 - 25,000 per month", null, "SAR MONTH 15000 25000"),
                c("EGP 20,000 - 30,000 per month", null, "EGP MONTH 20000 30000"),
                c("NOK 600,000 - 800,000", null, "NOK YEAR 600000 800000"),
                c("DKK 40,000 - 60,000 per month", null, "DKK MONTH 40000 60000"),
                c("SGD 120,000 - 150,000", null, "SGD YEAR 120000 150000"),
                c("20,000 - 30,000 CHF per year", null, "CHF YEAR 20000 30000"),
                c("$100,000 - $130,000 JPY", null, "JPY YEAR 100000 130000"),
                c("SGD S$8,000 - S$10,000 per month", null, "SGD MONTH 8000 10000"),
                c("Salary range: CAD 100,000 - 120,000 and USD 100,000 - 120,000", null, "CAD YEAR 100000 120000"),
                // English words that are also currency codes are not evidence
                c("$100,000 - $150,000 ALL levels", null, "USD YEAR 100000 150000"),
                c("$90,000 - $110,000 TOP talent", null, "USD YEAR 90000 110000"),
                c("TRY 50,000 - 60,000 per month", null, "-"),
                c("PEN 5,000 - 7,000 per month", null, "-"),
                c("ALL 100,000 - 120,000", null, "-"),
                c("MAD 20,000 - 30,000 per month", null, "-"),
                // case: the six tuned codes keep their case-insensitive reading, other codes need upper case
                c("chf 120,000 - 150,000", null, "-"),
                c("usd 100,000 - 120,000", null, "USD YEAR 100000 120000"),
                // unambiguous symbols
                c("S$8,000 - S$10,000 per month", null, "SGD MONTH 8000 10000"),
                c("R$ 8,000 - R$ 12,000 per month", null, "BRL MONTH 8000 12000"),
                c("MX$50,000 - MX$70,000 per month", null, "MXN MONTH 50000 70000"),
                c("NZ$100,000 - NZ$130,000", null, "NZD YEAR 100000 130000"),
                c("HK$40,000 - HK$60,000 per month", null, "HKD MONTH 40000 60000"),
                c("15,000 - 20,000 zł per month", null, "PLN MONTH 15000 20000"),
                c("80,000 - 100,000 Kč per month", null, "CZK MONTH 80000 100000"),
                c("₩50,000,000 - ₩70,000,000", null, "KRW YEAR 50000000 70000000"),
                c("₪25,000 - ₪35,000 per month", null, "ILS MONTH 25000 35000"),
                c("₺80,000 - ₺120,000 per month", null, "TRY MONTH 80000 120000"),
                c("₫20,000,000 - ₫30,000,000 per month", null, "VND MONTH 20000000 30000000"),
                c("฿50,000 - ฿80,000 per month", null, "THB MONTH 50000 80000"),
                c("₱30,000 - ₱45,000 per month", null, "PHP MONTH 30000 45000"),
                c("₦400,000 - ₦600,000 per month", null, "NGN MONTH 400000 600000"),
                c("₴40,000 - ₴60,000 per month", null, "UAH MONTH 40000 60000"),
                // ambiguous symbols need a country
                c("¥6,000,000 - ¥9,000,000", null, "-"),
                c("¥6,000,000 - ¥9,000,000", "JP", "JPY YEAR 6000000 9000000"),
                c("¥300,000 - ¥500,000", "CN", "CNY YEAR 300000 500000"),
                c("¥300,000 - ¥500,000", "US", "-"),
                c("kr 55,000 - 70,000 per month", null, "-"),
                c("kr 55,000 - 70,000 per month", "SE", "SEK MONTH 55000 70000"),
                c("55,000 - 70,000 kr per month", "NO", "NOK MONTH 55000 70000"),
                c("55,000 - 70,000 kr per month", "DK", "DKK MONTH 55000 70000"),
                c("55,000 - 70,000 kr per month", "US", "-"),
                c("JPY ¥6,000,000 - ¥9,000,000", null, "JPY YEAR 6000000 9000000"),
                c("CHF ¥6,000,000 - ¥9,000,000", "JP", "-"),
                c("SGD 8,000 - 10,000 monthly", null, "SGD MONTH 8000 10000"),
                c("SEK 55,000 - 70,000 monthly", null, "SEK YEAR 55000 70000"),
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
