package design.seekfolio.ingest;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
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
 * spaces between; after the second amount a code may be wrapped, as in "(USD)"). Codes come from a curated
 * list shown as stated and never converted: USD CAD AUD GBP EUR INR in any case, the {@link #SAFE_CODES} in
 * UPPER CASE only, and the {@link #COLLISION_PRONE_CODES} (PHP, COP ...) only as the sole evidence and
 * only in positions where a word cannot be mistaken for them. Any other code is not recognised.
 * Unambiguous signs ({@code S$ R$ MX$ NZ$ HK$ zł Kč ₩ ₪ ₺ ₫ ฿ ₱ ₦ ₴}) name their currency; {@code ¥} and
 * {@code kr} do so only with a country (JP, CN; SE, NO, DK), otherwise the range is skipped. A bare
 * {@code $} is USD unless a code names another currency (or, for CA and AU, the country says so and the text names no other code);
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
 * ignored ("$150,000 - $180,000 daily standups"). With no period evidence a tuned currency is yearly
 * only if both amounts are plausible for a year, which is what live.js did. Any other currency honours
 * every period word as stated, and with none is {@code UNSPECIFIED}: shown as stated, no period claimed.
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
    private static final String CORE_CODES = "USD|CAD|AUD|GBP|EUR|INR";

    /**
     * SAFE tier: real, current currencies whose codes do not collide with a word, acronym, company
     * or technology name. Recognised, in UPPER CASE only, wherever they are attached to the range.
     * Data-driven: extend this list from real crawl data, and only with codes that are SURE not to
     * collide with ordinary text.
     */
    static final List<String> SAFE_CODES = List.of(
            "CHF", "SGD", "JPY", "SEK", "NOK", "DKK", "PLN", "CZK", "HUF", "BGN", "RSD", "ZAR", "AED", "ILS",
            "KRW", "CNY", "HKD", "TWD", "NZD", "MXN", "BRL", "CLP", "THB", "MYR", "IDR", "VND", "PKR", "BDT",
            "LKR", "NGN", "KES", "EGP", "GHS", "UAH", "ISK");

    /**
     * COLLISION-PRONE tier: real currencies whose codes are also words, programming languages or
     * organisations ("PHP developers", "COP", "ARS Technica", "SAR team"). Accepted only under the
     * strict rules at {@link #COLLISION_PREFIX} and {@link #COLLISION_SUFFIX}, and only as the sole
     * currency evidence for the range. Data-driven, like {@link #SAFE_CODES}.
     *
     * <p>Every other ISO code (ALL TOP SOS BOB AMD CUP LEK MOP GEL ANG BAM LAK, the historical DEM ATS
     * ESP LTL PTE, the pseudo-currencies XAU XAG XDR XTS XXX) is NOT recognised in text.
     */
    static final List<String> COLLISION_PRONE_CODES = List.of("PHP", "COP", "ARS", "MAD", "TRY", "PEN", "RON", "SAR");

    /** Every currency code that text can name. */
    static final Set<String> ACTIVE_CURRENCIES;

    static {
        Set<String> active = new java.util.LinkedHashSet<>(Arrays.asList(CORE_CODES.split("\\|")));
        active.addAll(SAFE_CODES);
        active.addAll(COLLISION_PRONE_CODES);
        ACTIVE_CURRENCIES = Set.copyOf(active);
    }

    private static final String SAFE_RE = "(?-i:" + String.join("|", SAFE_CODES) + ")";
    private static final String COLLISION_RE = "(?-i:" + String.join("|", COLLISION_PRONE_CODES) + ")";
    private static final String ANY_CODE = CORE_CODES + "|" + SAFE_RE;
    /**
     * A collision-prone code before an amount counts only at the start of the text or after
     * punctuation: not when a word (optionally one space) precedes it ("Senior PHP 150,000").
     */
    private static final String COLLISION_PREFIX = "(?<![A-Za-z][ \\t\\r\\n\\x{00A0}]?)" + COLLISION_RE;
    /**
     * A collision-prone code after an amount counts only when no other word follows on the line,
     * except a period word ("150,000 PHP per month", but not "$120,000 PHP developers").
     */
    private static final String COLLISION_SUFFIX = COLLISION_RE
            + "(?![\\w/])(?![ \\t\\x{00A0}]{1,20}(?!(?:per|monthly|weekly|daily|hourly|yearly|annually)\\b)[A-Za-z])";
    /** Currency signs. Longest first, so that "US$" is read before "$". Rs and kr never inside a word. */
    private static final String SIGNS = "US\\$|CA\\$|AU\\$|MX\\$|NZ\\$|HK\\$|C\\$|A\\$|S\\$|R\\$|\\$|£|€|₹|¥|₩|₪|₺|₫|฿|₱|₦|₴|zł|Kč"
            + "|(?<![A-Za-z])(?:kr|Rs)\\.?(?![A-Za-z])";
    /** Signs that may also follow the amount ("15,000 zł", "80,000 Kč", "55,000 kr"). */
    private static final String SUFFIX_SIGNS = "zł|Kč|(?<![A-Za-z])kr\\.?(?![A-Za-z])|€|¥|₩|₪|₺|₫|฿|₱|₦|₴";
    /** A currency code, optionally followed by a symbol ("AUD $100,000", "USD$100,000"), or a symbol alone. */
    private static final String PREFIX = "(?:(?:" + ANY_CODE + ")(?:" + "[ \\t\\x{00A0}]{0,3}" + "(?:" + SIGNS + "))?|"
            + COLLISION_PREFIX + "|" + SIGNS + ")";
    private static final String NUMBER =
            "(?:\\d{1,3}(?:,\\d{2,3}){1,6}(?:\\.\\d{1,4})?|\\d{1,12}(?:\\.\\d{1,4})?)(?!\\d)";
    private static final String UNIT = "(?:" + WS + "{0,2}(?:lakhs?|lacs?|lpa|crores?|cr)\\b|(?:mm|[kKmM])\\b)";
    private static final String AFTER_CODE = "(?:" + HGAP + "(?:" + ANY_CODE + "|" + SUFFIX_SIGNS + ")(?![\\w/])"
            + "|" + HGAP + COLLISION_SUFFIX + ")?";
    /**
     * After the second amount a stated currency may be wrapped: "(USD)", ", USD", " USD)". It is
     * still attached to the range, so it beats a country's reading of a bare dollar sign.
     */
    /**
     * Currency named in words: "US", "U.S.", "US dollars", "United States dollar", "Canadian dollars",
     * "Australian dollars". The bare "US" is upper case only and not part of a word, a hyphenation or
     * a price ("US-based", "US$").
     */
    private static final String PHRASE = "(?:(?:(?-i:U\\.S\\.|US)|United[ \\t]{1,3}States)(?:[ \\t]{1,3}dollars?)?"
            + "|(?:Canadian|Australian)[ \\t]{1,3}dollars?)";
    private static final String AFTER_SECOND_PHRASE = "[ \\t\\x{00A0},(]{0,4}(?:in[ \\t]{1,3})?" + PHRASE + "(?![\\w/$:-])[ \\t)]{0,2}";
    private static final String AFTER_SECOND = "(?:[ \\t\\x{00A0},(]{0,4}(?:" + ANY_CODE + "|" + SUFFIX_SIGNS + ")(?![\\w/])[ \\t)]{0,2}"
            + "|" + HGAP + COLLISION_SUFFIX + "|" + AFTER_SECOND_PHRASE + ")?";

    private static final Pattern RANGE = Pattern.compile(
            "(?<![A-Za-z\\d.,])(?<p1>" + PREFIX + ")?" + HGAP + "(?<n1>" + NUMBER + ")(?<u1>" + UNIT + ")?"
                    + "(?<c1>" + AFTER_CODE + ")" + GAP + "(?:-|–|—|\\bto\\b)" + GAP
                    + "(?<p2>" + PREFIX + ")?" + HGAP + "(?<n2>" + NUMBER + ")(?<u2>" + UNIT + ")?"
                    + "(?<c2>" + AFTER_SECOND + ")",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern INDIAN_UNIT = Pattern.compile("lakhs?|lacs?|lpa|crores?|cr", Pattern.CASE_INSENSITIVE);
    private static final Pattern CURRENCY_TOKEN = Pattern.compile(
            SIGNS + "|" + ANY_CODE + "|" + COLLISION_RE + "|" + PHRASE, Pattern.CASE_INSENSITIVE);
    /** A currency named anywhere in the text in words or as USD in any case: vetoes the CA/AU tie-break. */
    private static final Pattern STATED_WORD = Pattern.compile(
            "(?<![A-Za-z$])usd(?![A-Za-z])|(?<![A-Za-z])(?:(?-i:U\\.S\\.|US)|United[ \\t]{1,3}States|American)[ \\t]{1,3}dollars?(?![A-Za-z])"
                    + "|(?<![A-Za-z])(?:Canadian|Australian)[ \\t]{1,3}dollars?(?![A-Za-z])", Pattern.CASE_INSENSITIVE);
    /** An upper-case code anywhere in the text, other than the tie-break's own, vetoes the tie-break. */
    private static final Pattern STATED_CODE = Pattern.compile(
            "(?<![A-Za-z$])(?:" + String.join("|", CORE_CODES.split("\\|")) + "|" + String.join("|", SAFE_CODES)
                    + ")(?![A-Za-z])|(?<![A-Za-z])US\\$");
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
        String bareDollar = bareDollarCurrency(head, country);
        Matcher m = RANGE.matcher(head);
        while (m.find()) {
            Optional<Salary> salary = interpret(head, m, country, bareDollar);
            if (salary.isPresent()) {
                return salary;
            }
        }
        return Optional.empty();
    }

    /**
     * What a bare dollar sign means: the country's dollar for CA and AU, USD otherwise. UNKNOWN OVER
     * GUESS: when the posting names any other currency anywhere in its text ("All amounts in USD",
     * "EUR bonus"), the country's reading is not trusted and the bare dollar stays USD, as in live.js.
     * The tie-break may only fill a gap, never contradict the text.
     */
    private static String bareDollarCurrency(String head, String country) {
        String viaCountry = country == null ? null : BARE_DOLLAR_BY_COUNTRY.get(country);
        if (viaCountry == null) {
            return "USD";
        }
        Matcher stated = STATED_CODE.matcher(head);
        while (stated.find()) {
            String code = stated.group().equals("US$") ? "USD" : stated.group();
            if (!code.equals(viaCountry)) {
                return "USD";
            }
        }
        Matcher words = STATED_WORD.matcher(head);
        while (words.find()) {
            String w = words.group().toLowerCase(Locale.ROOT);
            String code = w.startsWith("canadian") ? "CAD" : w.startsWith("australian") ? "AUD" : "USD";
            if (!code.equals(viaCountry)) {
                return "USD";
            }
        }
        return viaCountry;
    }

    private static Optional<Salary> interpret(String text, Matcher m, String country, String bareDollarCurrency) {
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
        Optional<String> currency = currency(m, indian, country, bareDollarCurrency);
        if (currency.isEmpty()) {
            return Optional.empty();
        }

        PayPeriod period = null;
        boolean lpa = isLpa(u1) || isLpa(u2);
        Optional<PayPeriod> strong = lpa ? Optional.of(PayPeriod.YEAR) : strongPeriod(tail(text, m.end()));
        boolean tabled = PayPlausibility.tabled(currency.get());
        if (strong.isPresent()) {
            period = strong.get();
        } else {
            Optional<PayPeriod> weak = weakPeriod(tail(text, m.end()));
            if (weak.isPresent()) {
                // For a currency with no tuned row there is no legacy reading to protect, so the
                // adjective is honoured as stated. For a tuned one it usually modifies a noun
                // ("monthly stipend"), so it counts only when the amounts cannot be a year; where
                // they fit both the year wins, as live.js showed.
                if (!tabled || (!PayPlausibility.plausible(currency.get(), PayPeriod.YEAR, min, max)
                        && PayPlausibility.plausible(currency.get(), weak.get(), min, max))) {
                    period = weak.get();
                }
            }
        }
        if (period == null) {
            // No period word. A tuned currency is a year when the amounts fit one (exactly today's
            // behaviour) and otherwise not pay. Any other currency is shown as stated with no period
            // claimed: we do not guess a year from the size of the numbers.
            period = tabled ? PayPeriod.YEAR : PayPeriod.UNSPECIFIED;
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
    private static Optional<String> currency(Matcher m, boolean indianUnit, String country, String bareDollarCurrency) {
        Set<String> strong = new LinkedHashSet<>();
        boolean bareDollar = false;
        boolean nonDollarSymbol = false;
        String ambiguous = null;
        boolean collision = false;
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
                } else if (ACTIVE_CURRENCIES.contains(t)) {
                    strong.add(t);
                    collision |= COLLISION_PRONE_CODES.contains(t);
                } else if (t.startsWith("CANADIAN")) {
                    strong.add("CAD");
                } else if (t.startsWith("AUSTRALIAN")) {
                    strong.add("AUD");
                } else if (t.startsWith("US") || t.startsWith("U.S.") || t.startsWith("UNITED")) {
                    strong.add("USD");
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
        if (collision && (strong.size() != 1 || bareDollar || ambiguous != null || indianUnit)) {
            return Optional.empty(); // a collision-prone code is accepted only as the sole evidence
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
        return bareDollar ? Optional.of(bareDollarCurrency) : Optional.empty();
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
