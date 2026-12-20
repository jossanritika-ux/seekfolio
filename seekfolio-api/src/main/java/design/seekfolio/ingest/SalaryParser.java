package design.seekfolio.ingest;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;

/**
 * Finds a stated pay range in posting text, with its currency and period. It never
 * guesses: when the currency or the period cannot be established from tokens attached
 * to the range, or the amounts are not plausible ({@link PayPlausibility}), the range
 * is skipped. Text elsewhere in the sentence, line or posting never decides pay.
 *
 * <p>With several ranges in the text, the first range that yields a salary wins.
 *
 * <p><b>Currency</b> comes only from tokens attached to the range: a symbol or code
 * directly before either amount, or a code directly after either amount (at most three
 * spaces between). Any ISO 4217 code counts, shown as stated and never converted: USD CAD AUD GBP
 * EUR INR in any case, every other code in UPPER CASE only, and not the codes in {@link #WORD_CODES}
 * that are also English words ("ALL levels"). Unambiguous signs ({@code S$ R$ MX$ NZ$ HK$ zł Kč ₩ ₪
 * ₺ ₫ ฿ ₱ ₦ ₴}) name their currency; {@code ¥} and {@code kr} do so only with a country (JP, CN; SE,
 * NO, DK), otherwise the range is skipped. A bare {@code $} is USD unless a code names another currency;
 * a symbol that is not a dollar ({@code £ € ₹}) beside a bare {@code $}, two different
 * currencies, an Indian unit beside a bare {@code $}, or no
 * evidence at all, skip the range.
 *
 * <p><b>Period</b> comes only from a token after the second amount, on the same line, with
 * no sentence end in between. An explicit token ({@code per hour}, {@code /mo}, {@code a week},
 * {@code annually}) directly after the range (only whitespace, a currency code, "each", "gross"
 * or "net" between) is STRONG: if the amounts fail that
 * period's plausibility the range is skipped (so "$150,000 - $180,000 per hour" is not pay).
 * An adjective ({@code hourly}, {@code daily}, {@code weekly}, {@code monthly}) counts only
 * directly after the range and only when the amounts are plausible for it; otherwise it is
 * ignored ("$150,000 - $180,000 daily standups"). With no period evidence the range is yearly
 * only if both amounts are plausible for a year, which is what live.js did.
 *
 * <p>A range whose very next word is {@code bonus}, {@code equity}, {@code funding} and the like
 * is not pay and is skipped: showing a bonus as a salary is the worst outcome, wrong pay stated
 * confidently.
 *
 * <p>Every quantifier is bounded and only the first {@value #MAX_TEXT} characters are read,
 * so a hostile posting costs linear time and no deep recursion.
 */
final class SalaryParser {

    /**
     * Text beyond this is ignored. A real posting is a few thousand characters; the cap
     * keeps a pathological one from costing more than a fixed amount of work.
     */
    static final int MAX_TEXT = 100_000;

    private static final int TAIL = 48;

    private static final String WS = JsRegex.WHITESPACE;
    private static final String GAP = WS + "{0,3}";
    /** Spaces within one line: evidence attached to a range never sits on the next line. */
    private static final String HGAP = "[ \\t\\x{00A0}]{0,3}";
    /** The six currencies with a tuned plausibility row: these codes are matched in any case ("usd"). */
    private static final String SUPPORTED_CODE = "USD|CAD|AUD|GBP|EUR|INR";

    /**
     * ISO 4217 codes that are also English words. They are never read as a currency in text:
     * "$100,000 - $150,000 ALL levels" is dollars, and "TRY 50,000" is not a lira price.
     * (Structured pay from a source may still name them; only free text is this cautious.)
     */
    static final Set<String> WORD_CODES = Set.of(
            "ALL", "TRY", "TOP", "PEN", "SOS", "MAD", "LAK", "MOP", "GEL", "ANG", "BAM");

    /**
     * Every other ISO 4217 code, matched in UPPER CASE only ("chf" or "Sek" is a word, not a
     * currency). Taken from the JDK so that supporting a currency is recognising and labelling it.
     */
    private static final String OTHER_CODES;

    static {
        java.util.TreeSet<String> others = new java.util.TreeSet<>(PayPlausibility.isoCodes());
        others.removeAll(WORD_CODES);
        others.removeAll(java.util.Arrays.asList(SUPPORTED_CODE.split("\\|")));
        OTHER_CODES = "(?-i:" + String.join("|", others) + ")";
    }

    private static final String ANY_CODE = SUPPORTED_CODE + "|" + OTHER_CODES;
    /** Currency signs. Longest first, so that "US$" is read before "$" and "NZ$" before "Z". */
    private static final String SIGNS = "US\\$|CA\\$|AU\\$|MX\\$|NZ\\$|HK\\$|C\\$|A\\$|S\\$|R\\$|\\$|£|€|₹|¥|₩|₪|₺|₫|฿|₱|₦|₴|zł|Kč|kr\\.?|Rs\\.?";
    /** Signs that may also follow the amount ("15,000 zł", "80,000 Kč", "55,000 kr"). */
    private static final String SUFFIX_SIGNS = "zł|Kč|kr\\.?|€|¥|₩|₪|₺|₫|฿|₱|₦|₴";
    /** A currency code, optionally followed by a symbol ("AUD $100,000", "USD$100,000"), or a symbol alone. */
    private static final String PREFIX = "(?:(?:" + ANY_CODE + ")(?:" + "[ \\t\\x{00A0}]{0,3}" + "(?:" + SIGNS + "))?|" + SIGNS + ")";
    private static final String NUMBER =
            "(?:\\d{1,3}(?:,\\d{2,3}){1,6}(?:\\.\\d{1,4})?|\\d{1,12}(?:\\.\\d{1,4})?)(?!\\d)";
    private static final String UNIT = "(?:" + WS + "{0,2}(?:lakhs?|lacs?|lpa|crores?|cr)\\b|(?:mm|[kKmM])\\b)";
    private static final String AFTER_CODE = "(?:" + HGAP + "(?:" + ANY_CODE + "|" + SUFFIX_SIGNS + ")(?![\\w/]))?";

    private static final Pattern RANGE = Pattern.compile(
            "(?<![A-Za-z\\d.,])(?<p1>" + PREFIX + ")?" + HGAP + "(?<n1>" + NUMBER + ")(?<u1>" + UNIT + ")?"
                    + "(?<c1>" + AFTER_CODE + ")" + GAP + "(?:-|–|—|\\bto\\b)" + GAP
                    + "(?<p2>" + PREFIX + ")?" + HGAP + "(?<n2>" + NUMBER + ")(?<u2>" + UNIT + ")?"
                    + "(?<c2>" + AFTER_CODE + ")",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern INDIAN_UNIT = Pattern.compile("lakhs?|lacs?|lpa|crores?|cr", Pattern.CASE_INSENSITIVE);
    private static final Pattern CURRENCY_TOKEN = Pattern.compile(
            SIGNS + "|" + ANY_CODE, Pattern.CASE_INSENSITIVE);
    private static final Map<String, String> BARE_DOLLAR_BY_COUNTRY = Map.of("CA", "CAD", "AU", "AUD");

    /** Signs that name one currency whatever the country. Upper-case keys. */
    private static final Map<String, String> SYMBOLS = Map.ofEntries(
            Map.entry("US$", "USD"), Map.entry("CA$", "CAD"), Map.entry("C$", "CAD"),
            Map.entry("AU$", "AUD"), Map.entry("A$", "AUD"), Map.entry("S$", "SGD"),
            Map.entry("R$", "BRL"), Map.entry("MX$", "MXN"), Map.entry("NZ$", "NZD"), Map.entry("HK$", "HKD"),
            Map.entry("£", "GBP"), Map.entry("€", "EUR"), Map.entry("₹", "INR"),
            Map.entry("RS", "INR"), Map.entry("RS.", "INR"),
            Map.entry("ZŁ", "PLN"), Map.entry("KČ", "CZK"), Map.entry("₩", "KRW"), Map.entry("₪", "ILS"),
            Map.entry("₺", "TRY"), Map.entry("₫", "VND"), Map.entry("฿", "THB"), Map.entry("₱", "PHP"),
            Map.entry("₦", "NGN"), Map.entry("₴", "UAH"));

    /**
     * Signs shared by several currencies. They name a currency only with a country: the yen sign is
     * also the yuan sign, and kr is the Swedish, Norwegian and Danish krona. Anywhere else: no pay.
     */
    private static final Map<String, Map<String, String>> AMBIGUOUS = Map.of(
            "¥", Map.of("JP", "JPY", "CN", "CNY"),
            "KR", Map.of("SE", "SEK", "NO", "NOK", "DK", "DKK"),
            "KR.", Map.of("SE", "SEK", "NO", "NOK", "DK", "DKK"));

    /** Explicit period tokens. */
    private static final Map<PayPeriod, Pattern> STRONG = new EnumMap<>(PayPeriod.class);
    private static final Pattern WEAK = Pattern.compile("^" + WS + "{0,3}(hourly|daily|weekly|monthly)\\b",
            Pattern.CASE_INSENSITIVE);

    /**
     * What may sit between the range and its period word: whitespace and a currency code or
     * "each", "gross", "net". A comma, colon, bracket, dash or any other word ends the search,
     * so "$150,000 - $180,000, 3 days a week" is a schedule, not a pay period.
     */
    private static final String FILLER = "^(?:" + WS + "{1,3}(?:" + ANY_CODE + "|each|gross|net)\\b)*" + WS + "{0,3}";

    /** The word right after a range that makes it something other than pay. Only the next word counts. */
    private static final Pattern NOT_PAY = Pattern.compile(
            "^" + WS + "{0,3}(?:bonus(?:es)?|equity|stock|options|funding|raised|revenue|ARR|valuation|commission|signing)\\b",
            Pattern.CASE_INSENSITIVE);

    static {
        strong(PayPeriod.HOUR, "/" + WS + "?(?:hr|hour)\\b|per" + WS + "{1,3}hour\\b|\\ban" + WS + "{1,3}hour\\b|\\bp\\.h\\.");
        strong(PayPeriod.DAY, "/" + WS + "?day\\b|per" + WS + "{1,3}day\\b|\\ba" + WS + "{1,3}day\\b");
        strong(PayPeriod.WEEK, "/" + WS + "?(?:wk|week)\\b|per" + WS + "{1,3}week\\b|\\ba" + WS + "{1,3}week\\b");
        strong(PayPeriod.MONTH, "/" + WS + "?(?:mo|month)\\b|per" + WS + "{1,3}month\\b|\\ba" + WS + "{1,3}month\\b|\\bp\\.m\\.");
        strong(PayPeriod.YEAR, "/" + WS + "?(?:yr|year)\\b|per" + WS + "{1,3}year\\b|per" + WS + "{1,3}annum\\b|\\bp\\.a\\.|"
                + "\\bannual(?:ly)?\\b|\\ba" + WS + "{1,3}year\\b|\\byearly\\b|\\bLPA\\b");
    }

    private static void strong(PayPeriod period, String regex) {
        STRONG.put(period, Pattern.compile(FILLER + "(?:" + regex + ")", Pattern.CASE_INSENSITIVE));
    }

    private SalaryParser() {
    }

    /** Same as {@link #fromText(String, String)} with no known country. */
    static Optional<Salary> fromText(String text) {
        return fromText(text, null);
    }

    /**
     * The first range that yields a salary, or empty. {@code country} (ISO alpha-2, may be null)
     * only decides what a BARE dollar sign means: CA is CAD, AU is AUD, everything else USD.
     * Explicit codes and symbols in the text always win, and country is never evidence against them.
     */
    static Optional<Salary> fromText(String text, String country) {
        if (text == null) {
            return Optional.empty();
        }
        String head = text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
        Matcher m = RANGE.matcher(head);
        while (m.find()) {
            Optional<Salary> salary = interpret(head, m, country);
            if (salary.isPresent()) {
                return salary;
            }
        }
        return Optional.empty();
    }

    private static Optional<Salary> interpret(String text, Matcher m, String country) {
        if (NOT_PAY.matcher(text.substring(m.end(), Math.min(text.length(), m.end() + TAIL))).find()) {
            return Optional.empty();
        }
        String u1 = m.group("u1");
        String u2 = m.group("u2");
        // A unit written once ("18 - 25 LPA", "$150-180k") applies to both amounts.
        BigDecimal min = amount(m.group("n1"), u1 != null ? u1 : u2);
        BigDecimal max = amount(m.group("n2"), u2);

        boolean indian = (u1 != null && INDIAN_UNIT.matcher(u1.strip()).matches())
                || (u2 != null && INDIAN_UNIT.matcher(u2.strip()).matches());
        Optional<String> currency = currency(m, indian, country);
        if (currency.isEmpty()) {
            return Optional.empty();
        }

        PayPeriod period = null;
        boolean lpa = isLpa(u1) || isLpa(u2);
        Optional<PayPeriod> strong = lpa ? Optional.of(PayPeriod.YEAR) : strongPeriod(tail(text, m.end()));
        boolean canBeYear = PayPlausibility.canBeYear(currency.get(), min, max);
        if (strong.isPresent()) {
            period = strong.get();
        } else {
            Optional<PayPeriod> weak = weakPeriod(tail(text, m.end()));
            // An adjective usually modifies a noun ("monthly stipend"), so it counts only when the
            // amounts cannot be a year. Where they fit both (e.g. INR 200,000 - 300,000 "monthly")
            // the year wins: a known ambiguity, resolved toward what live.js showed.
            if (weak.isPresent() && !canBeYear && PayPlausibility.plausible(currency.get(), weak.get(), min, max)) {
                period = weak.get();
            }
        }
        if (period == null) {
            if (!canBeYear) {
                return Optional.empty(); // no period word and not a year's pay: never guess
            }
            period = PayPeriod.YEAR;
        }
        return PayPlausibility.plausible(currency.get(), period, min, max)
                ? Optional.of(new Salary(min, max, currency.get(), period)) : Optional.empty();
    }

    private static boolean isLpa(String unit) {
        return unit != null && unit.strip().equalsIgnoreCase("lpa");
    }

    private static BigDecimal amount(String digits, String unit) {
        BigDecimal value = new BigDecimal(digits.replace(",", ""));
        if (unit == null) {
            return value;
        }
        return value.multiply(switch (unit.strip().toLowerCase(Locale.ROOT)) {
            case "k" -> BigDecimal.valueOf(1_000);
            case "m", "mm" -> BigDecimal.valueOf(1_000_000);
            case "lakh", "lakhs", "lac", "lacs", "lpa" -> BigDecimal.valueOf(100_000);
            case "crore", "crores", "cr" -> BigDecimal.valueOf(10_000_000);
            default -> BigDecimal.ONE;
        });
    }

    /**
     * Only the four tokens attached to the range count. An explicit code beats a bare dollar
     * sign ("AUD $100,000", "$100,000 CAD"); two different currencies, or a non-dollar symbol
     * ({@code £ € ₹}) beside a bare dollar sign, are a contradiction and give empty.
     */
    private static Optional<String> currency(Matcher m, boolean indianUnit, String country) {
        Set<String> strong = new LinkedHashSet<>();
        boolean bareDollar = false;
        boolean nonDollarSymbol = false;
        String ambiguous = null;
        for (String group : new String[] {"p1", "c1", "p2", "c2"}) {
            String token = m.group(group);
            if (token == null || token.isBlank()) {
                continue;
            }
            Matcher parts = CURRENCY_TOKEN.matcher(token);
            while (parts.find()) {
                String t = parts.group().toUpperCase(Locale.ROOT);
                if (t.equals("$")) {
                    bareDollar = true;
                } else if (AMBIGUOUS.containsKey(t)) {
                    ambiguous = t;
                } else if (SYMBOLS.containsKey(t)) {
                    strong.add(SYMBOLS.get(t));
                    nonDollarSymbol |= !t.endsWith("$");
                } else if (PayPlausibility.supported(t)) {
                    strong.add(t);
                } else {
                    return Optional.empty(); // an unknown currency marker: never a guess
                }
            }
        }
        if (ambiguous != null) {
            Map<String, String> byCountry = AMBIGUOUS.get(ambiguous);
            if (strong.isEmpty()) {
                String resolved = country == null ? null : byCountry.get(country);
                if (resolved == null) {
                    return Optional.empty(); // the sign alone does not say which currency
                }
                strong.add(resolved);
            } else if (!byCountry.values().containsAll(strong)) {
                return Optional.empty(); // a sign and a code that is not one of its currencies
            }
            nonDollarSymbol = true;
        }
        if (indianUnit) {
            strong.add("INR");
            nonDollarSymbol |= bareDollar;
        }
        if (strong.size() > 1 || (nonDollarSymbol && bareDollar)) {
            return Optional.empty();
        }
        if (strong.size() == 1) {
            return Optional.of(strong.iterator().next());
        }
        // Only a bare dollar sign takes its meaning from the country; no sign at all stays empty.
        return bareDollar ? Optional.of(BARE_DOLLAR_BY_COUNTRY.getOrDefault(country == null ? "" : country, "USD"))
                : Optional.empty();
    }

    /** The text after the range up to the end of its clause: the line, a {@code ;}, or a full stop that ends a sentence. */
    private static String tail(String text, int from) {
        String s = text.substring(from, Math.min(text.length(), from + TAIL));
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean end = c == '\n' || c == '\r' || c == ';'
                    || (c == '.' && (i + 1 == s.length() || Character.isWhitespace(s.charAt(i + 1))));
            if (end) {
                // Keep a '.' that closes an abbreviation token such as "p.a." in the clause.
                return c == '.' ? s.substring(0, i + 1) : s.substring(0, i);
            }
        }
        return s;
    }

    private static Optional<PayPeriod> strongPeriod(String clause) {
        for (Map.Entry<PayPeriod, Pattern> entry : STRONG.entrySet()) {
            if (entry.getValue().matcher(clause).find()) {
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    private static Optional<PayPeriod> weakPeriod(String clause) {
        Matcher w = WEAK.matcher(clause);
        if (!w.find()) {
            return Optional.empty();
        }
        return Optional.of(switch (w.group(1).toLowerCase(Locale.ROOT)) {
            case "hourly" -> PayPeriod.HOUR;
            case "daily" -> PayPeriod.DAY;
            case "weekly" -> PayPeriod.WEEK;
            default -> PayPeriod.MONTH;
        });
    }
}
