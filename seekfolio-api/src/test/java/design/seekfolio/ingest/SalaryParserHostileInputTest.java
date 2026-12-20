package design.seekfolio.ingest;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** A posting is untrusted. One hostile megabyte must neither throw nor cost more than two seconds
 * (linear work takes milliseconds; the limit is loose so a loaded machine cannot fail the pre-commit hook). */
class SalaryParserHostileInputTest {

    private static final int SIZE = 1_000_000;
    private static final Duration LIMIT = Duration.ofMillis(2000);

    private static void finishesQuickly(String hostile) {
        assertThat(hostile.length()).isGreaterThanOrEqualTo(SIZE);
        assertTimeoutPreemptively(LIMIT, () -> SalaryParser.fromText(hostile));
    }

    @Test
    void aRunOfCommaGroupsDoesNotOverflowTheStack() {
        finishesQuickly("$1" + ",000".repeat(SIZE / 4 + 1));
        finishesQuickly("$1,000,000,".repeat(SIZE / 11 + 1));
    }

    @Test
    void aLongDigitRunWithNoRangeIsLinear() {
        finishesQuickly("1".repeat(SIZE));
        finishesQuickly("$" + "1".repeat(SIZE));
        finishesQuickly("1,".repeat(SIZE / 2 + 1));
    }

    @Test
    void aHugeNumberIsNotParsedIntoABigDecimal() {
        finishesQuickly("$" + "1".repeat(SIZE) + " - $" + "1".repeat(200_000) + " per hour");
    }

    @Test
    void manyDollarSignsFollowedByDigitsAreLinear() {
        finishesQuickly("$1".repeat(SIZE / 2 + 1));
        finishesQuickly("$ ".repeat(SIZE / 2) + "100,000");
    }

    @Test
    void aLongLineOfDashesAndSpacesIsLinear() {
        finishesQuickly("$100,000" + " - ".repeat(SIZE / 3 + 1));
        finishesQuickly("- ".repeat(SIZE / 2) + "$100,000 -");
    }

    @Test
    void onlyTheFirstHundredThousandCharactersAreRead() {
        String lateRange = "x".repeat(SalaryParser.MAX_TEXT + 10) + " $120,000 - $150,000";
        assertThat(SalaryParser.fromText(lateRange)).isEmpty();
        String earlyRange = "$120,000 - $150,000 " + "x".repeat(SalaryParser.MAX_TEXT);
        assertThat(SalaryParser.fromText(earlyRange)).isPresent();
    }

    @Test
    void manyCurrencyCodesAndSignsAreLinear() {
        finishesQuickly("CHF ".repeat(SIZE / 4 + 1));
        finishesQuickly("CHF 1 - ".repeat(SIZE / 8 + 1));
        finishesQuickly("NZ$ S$ R$ zł kr ¥ ".repeat(SIZE / 15 + 1));
        finishesQuickly("SGD$ 1,000 - SGD".repeat(SIZE / 10 + 1));
        finishesQuickly("A".repeat(SIZE));
    }

    @Test
    void collisionProneCodesAndWrappedCodesAreLinear() {
        finishesQuickly("1 - 2 PHP        ".repeat(SIZE / 10 + 1));
        finishesQuickly("PHP 1 - 2 ( , ) ".repeat(SIZE / 10 + 1));
        finishesQuickly("$1 - $2 (".repeat(SIZE / 5 + 1));
        finishesQuickly("1 - 2 ,,,,,,,,,,,,,,,,USD".repeat(SIZE / 10 + 1));
        finishesQuickly("SEK ".repeat(SIZE / 4 + 1));
    }
}
