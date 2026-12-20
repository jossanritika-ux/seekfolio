package design.seekfolio.ingest;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The country of a job, from its location text, only when that text names exactly one.
 * Anything ambiguous gives empty: the country decides what a bare {@code $} means, and a
 * wrong guess would show wrong pay as fact.
 *
 * <p>Rules. The location is split into segments ({@code ; | / or •}); every segment must resolve
 * to the same single country. Within a segment, comma- and dash-separated parts give evidence:
 * a country name, a subdivision (US state, Canadian province, Australian state; a two-letter
 * code only after a comma), or a city. Each piece names a set of possible countries and the
 * answer is their intersection, so "Paris, TX" is the US, "London, ON" is Canada,
 * "Dublin, CA" is the US and "Springfield, IN" is nothing. A city alone resolves only if it has a
 * dominant country ("Sydney" yes, "Perth" no). Regions ("Europe"), filler ("Remote") and unknown
 * words give no evidence; a segment with none gives empty.
 *
 * <p>All tables are in this class, one entry per line, so adding a place is one line.
 * The input is never logged.
 */
public final class CountryResolver {

    private record City(String primary, Set<String> alts) {
        Set<String> all() {
            Set<String> s = new HashSet<>(alts);
            if (primary != null) {
                s.add(primary);
            }
            return s;
        }
    }

    static final Pattern FILLER_WORDS = Pattern.compile("\\b(?:remote|hybrid|onsite|on-site|anywhere|flexible|based)\\b");
    /** No real location is this long; anything longer is not read at all (hostile input costs nothing). */
    static final int MAX_LOCATION = 1_000;

    private static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());
    /**
     * Subdivision codes that are also the code of a country (AR, CO, IL, PE, SK, MA ...). After a comma
     * such a code is trusted only beside positive evidence of the same country, see {@link #resolveSegment}.
     */
    private static final Set<String> COLLIDING = new HashSet<>();

    private static final Map<String, String> COUNTRY_NAMES = new HashMap<>();
    private static final Map<String, Set<String>> CODES = new HashMap<>(); // two-letter token after a separator
    private static final Map<String, String> SUBDIVISION_NAMES = new HashMap<>();
    private static final Map<String, City> CITIES = new HashMap<>();
    /** Subdivision code to its country, first registration wins (WA is Washington, not Western Australia). */
    private static final Map<String, String> SUB_CODES = new HashMap<>();
    /** Countries and cities {@link #resolveAll} knows beyond the tables {@link #resolve} uses, which stay as they were. */
    private static final Map<String, String> EXTRA_COUNTRY_NAMES = new HashMap<>();
    private static final Map<String, String> WORLD_CITIES = new HashMap<>();
    private static final Set<String> REGIONS = Set.of("north america", "europe", "emea", "apac", "latam", "global",
            "worldwide", "asia", "americas", "european union", "eu", "south america", "middle east", "africa");

    private static void country(String code, String... names) {
        for (String n : names) {
            COUNTRY_NAMES.put(n, code);
        }
        CODES.computeIfAbsent(code.toLowerCase(Locale.ROOT), k -> new HashSet<>()).add(code);
    }

    private static void subdivisions(String country, String codes, String... names) {
        for (String c : codes.split(" ")) {
            CODES.computeIfAbsent(c.toLowerCase(Locale.ROOT), k -> new HashSet<>()).add(country);
            SUB_CODES.putIfAbsent(c, country);
            if (ISO_COUNTRIES.contains(c.toUpperCase(Locale.ROOT))) {
                COLLIDING.add(c);
            }
        }
        for (String n : names) {
            SUBDIVISION_NAMES.put(n, country);
        }
    }

    private static void cities(String country, String... names) {
        for (String n : names) {
            CITIES.put(n, new City(country, Set.of()));
        }
    }

    private static void extraCountry(String code, String... names) {
        for (String n : names) {
            EXTRA_COUNTRY_NAMES.put(n, code);
        }
    }

    private static void worldCities(String country, String... names) {
        for (String n : names) {
            WORLD_CITIES.put(n, country);
        }
    }

    /** A city that is also somewhere else: {@code primary} may be null when no reading dominates. */
    private static void city(String name, String primary, String... alts) {
        CITIES.put(name, new City(primary, Set.of(alts)));
    }

    static {
        country("US", "united states", "united states of america", "usa", "us", "america");
        country("CA", "canada");
        country("GB", "united kingdom", "uk", "great britain", "britain", "england", "scotland", "wales", "northern ireland");
        country("IE", "ireland", "republic of ireland");
        country("DE", "germany", "deutschland");
        country("FR", "france");
        country("NL", "netherlands", "the netherlands", "holland");
        country("SE", "sweden");
        country("IL", "israel");
        country("IN", "india");
        country("SG", "singapore");
        country("AU", "australia");
        country("JP", "japan");
        country("MX", "mexico");
        country("BR", "brazil", "brasil");
        country("NZ", "new zealand");
        country("ES", "spain");
        country("IT", "italy");
        country("PL", "poland");
        country("PT", "portugal");
        country("CH", "switzerland");
        country("DK", "denmark");
        country("NO", "norway");
        country("FI", "finland");
        country("BE", "belgium");
        country("AT", "austria");
        country("CN", "china");
        country("HK", "hong kong");
        country("KR", "south korea");
        country("AE", "united arab emirates", "uae");
        CODES.computeIfAbsent("uk", k -> new HashSet<>()).add("GB");

        subdivisions("US", "al ak az ar ca co ct de fl ga hi id il in ia ks ky la me md ma mi mn ms mo mt ne nv nh nj nm ny nc nd oh ok or pa ri sc sd tn tx ut vt va wa wv wi wy dc",
                "alabama", "alaska", "arizona", "arkansas", "california", "colorado", "connecticut", "delaware", "florida",
                "hawaii", "idaho", "illinois", "indiana", "iowa", "kansas", "kentucky", "louisiana", "maine", "maryland",
                "massachusetts", "michigan", "minnesota", "mississippi", "missouri", "montana", "nebraska", "nevada",
                "new hampshire", "new jersey", "new mexico", "new york", "north carolina", "north dakota", "ohio",
                "oklahoma", "oregon", "pennsylvania", "rhode island", "south carolina", "south dakota", "tennessee",
                "texas", "utah", "vermont", "virginia", "washington", "west virginia", "wisconsin", "wyoming",
                "district of columbia");
        subdivisions("CA", "on bc qc ab mb sk ns nb nl pe yt nt nu",
                "ontario", "british columbia", "quebec", "alberta", "manitoba", "saskatchewan", "nova scotia",
                "new brunswick", "newfoundland and labrador", "prince edward island");
        subdivisions("AU", "nsw vic qld tas act wa nt",
                "new south wales", "queensland", "tasmania", "western australia", "south australia", "northern territory");

        cities("US", "new york city", "nyc", "san francisco", "seattle", "los angeles", "chicago", "boston", "austin",
                "denver", "atlanta", "portland", "miami", "dallas", "houston", "san diego", "san jose", "palo alto",
                "mountain view", "menlo park", "redwood city", "brooklyn", "philadelphia", "phoenix", "minneapolis",
                "salt lake city", "raleigh", "pittsburgh", "detroit", "nashville", "sunnyvale", "cupertino");
        cities("CA", "toronto", "montreal", "ottawa", "calgary", "edmonton", "winnipeg", "quebec city", "halifax", "mississauga");
        city("vancouver", "CA", "US");
        city("victoria", null, "AU", "CA");
        cities("AU", "brisbane", "adelaide", "canberra", "gold coast");
        city("sydney", "AU", "CA");
        city("melbourne", "AU", "US");
        city("perth", null, "AU", "GB");
        city("london", "GB", "CA");
        city("manchester", "GB", "US");
        city("birmingham", "GB", "US");
        cities("GB", "edinburgh", "glasgow", "bristol", "leeds");
        city("dublin", "IE", "US");
        cities("IE", "cork", "galway");
        cities("IN", "bengaluru", "bangalore", "hyderabad", "mumbai", "delhi", "new delhi", "gurgaon", "gurugram", "noida", "pune", "chennai", "kolkata");
        cities("DE", "berlin", "munich", "hamburg", "frankfurt", "cologne");
        city("paris", "FR", "US");
        cities("NL", "amsterdam", "rotterdam");
        cities("SE", "stockholm", "gothenburg");
        cities("IL", "tel aviv", "jerusalem", "haifa");
        cities("JP", "tokyo", "osaka", "kyoto", "yokohama", "fukuoka");
        cities("BR", "sao paulo", "rio de janeiro", "brasilia", "curitiba", "belo horizonte", "porto alegre");
        cities("MX", "mexico city", "cdmx", "guadalajara", "monterrey", "tijuana", "puebla");
        cities("IN", "delhi ncr", "ncr", "greater noida", "ahmedabad", "jaipur", "kochi", "chandigarh", "indore", "coimbatore", "thiruvananthapuram");
        cities("DE", "dusseldorf", "stuttgart", "leipzig");
        cities("FR", "lyon", "marseille", "toulouse");
        cities("NL", "the hague", "utrecht", "eindhoven");
        cities("SE", "malmo");
        cities("IL", "herzliya", "ramat gan", "petah tikva");
        cities("GB", "belfast", "cardiff", "liverpool", "sheffield", "nottingham");
        cities("CA", "saskatoon", "regina", "kitchener");
        city("waterloo", "CA", "US");
        cities("US", "orlando", "tampa", "charlotte", "columbus", "baltimore", "las vegas", "sacramento", "oakland",
                "santa clara", "irvine", "boulder", "san mateo", "santa monica", "boise", "indianapolis", "kansas city",
                "st louis", "new orleans", "omaha", "durham", "little rock", "tucson", "huntsville", "bozeman", "missoula",
                "baton rouge", "billings");
    }

    static {
        extraCountry("CZ", "czech republic", "czechia");
        extraCountry("QA", "qatar");
        extraCountry("SA", "saudi arabia", "ksa");
        extraCountry("TR", "turkey", "turkiye");
        extraCountry("ZA", "south africa");
        extraCountry("AR", "argentina");
        extraCountry("CO", "colombia");
        extraCountry("CL", "chile");
        extraCountry("PE", "peru");
        extraCountry("UY", "uruguay");
        extraCountry("CR", "costa rica");
        extraCountry("EG", "egypt");
        extraCountry("NG", "nigeria");
        extraCountry("KE", "kenya");
        extraCountry("GH", "ghana");
        extraCountry("MA", "morocco");
        extraCountry("RO", "romania");
        extraCountry("HU", "hungary");
        extraCountry("GR", "greece");
        extraCountry("UA", "ukraine");
        extraCountry("BG", "bulgaria");
        extraCountry("RS", "serbia");
        extraCountry("HR", "croatia");
        extraCountry("EE", "estonia");
        extraCountry("LV", "latvia");
        extraCountry("LT", "lithuania");
        extraCountry("SK", "slovakia");
        extraCountry("SI", "slovenia");
        extraCountry("LU", "luxembourg");
        extraCountry("IS", "iceland");
        extraCountry("CY", "cyprus");
        extraCountry("MT", "malta");
        extraCountry("PH", "philippines");
        extraCountry("VN", "vietnam");
        extraCountry("TH", "thailand");
        extraCountry("MY", "malaysia");
        extraCountry("ID", "indonesia");
        extraCountry("TW", "taiwan");
        extraCountry("PK", "pakistan");
        extraCountry("BD", "bangladesh");
        extraCountry("LK", "sri lanka");
        extraCountry("BH", "bahrain");
        extraCountry("KW", "kuwait");
        extraCountry("JO", "jordan");

        worldCities("PL", "warsaw", "krakow", "wroclaw", "gdansk", "poznan");
        worldCities("ES", "barcelona", "madrid", "valencia", "seville", "malaga");
        worldCities("PT", "lisbon", "porto");
        worldCities("IT", "milan", "rome", "turin", "florence");
        worldCities("QA", "doha");
        worldCities("AE", "dubai", "abu dhabi");
        worldCities("SA", "riyadh", "jeddah");
        worldCities("EG", "cairo");
        worldCities("TR", "istanbul", "ankara");
        worldCities("ZA", "johannesburg", "cape town");
        worldCities("NG", "lagos");
        worldCities("KE", "nairobi");
        worldCities("CZ", "prague", "brno");
        worldCities("AT", "vienna");
        worldCities("CH", "zurich", "geneva", "basel");
        worldCities("BE", "brussels", "antwerp");
        worldCities("DK", "copenhagen");
        worldCities("NO", "oslo");
        worldCities("FI", "helsinki");
        worldCities("HU", "budapest");
        worldCities("RO", "bucharest", "cluj-napoca", "cluj");
        worldCities("GR", "athens");
        worldCities("UA", "kyiv", "kiev");
        worldCities("BG", "sofia");
        worldCities("RS", "belgrade");
        worldCities("HR", "zagreb");
        worldCities("EE", "tallinn");
        worldCities("LV", "riga");
        worldCities("LT", "vilnius");
        worldCities("LU", "luxembourg city");
        worldCities("IS", "reykjavik");
        worldCities("DE", "nuremberg", "hanover");
        worldCities("FR", "nice", "bordeaux");
        worldCities("GB", "cambridge", "oxford");
        worldCities("PK", "karachi", "lahore", "islamabad");
        worldCities("BD", "dhaka");
        worldCities("LK", "colombo");
        worldCities("MY", "kuala lumpur");
        worldCities("TH", "bangkok");
        worldCities("VN", "ho chi minh city", "hanoi");
        worldCities("PH", "manila");
        worldCities("ID", "jakarta");
        worldCities("TW", "taipei");
        worldCities("KR", "seoul");
        worldCities("CN", "beijing", "shanghai", "shenzhen", "guangzhou", "hangzhou");
        worldCities("NZ", "auckland", "wellington");
        worldCities("AR", "buenos aires");
        worldCities("CL", "santiago");
        worldCities("CO", "bogota", "medellin");
        worldCities("PE", "lima");
        worldCities("UY", "montevideo");
        worldCities("US", "sf", "washington dc", "washington d c");
    }

    private CountryResolver() {
    }

    /** The one country every segment of the location names, upper-case ISO 3166-1 alpha-2, or empty. */
    public static Optional<String> resolve(String location) {
        if (location == null || location.isBlank()) {
            return Optional.empty();
        }
        if (location.length() > MAX_LOCATION) {
            return Optional.empty();
        }
        String found = null;
        for (String segment : segments(location)) {
            Optional<String> country = resolveSegment(segment);
            if (country.isEmpty() || (found != null && !found.equals(country.get()))) {
                return Optional.empty();
            }
            found = country.get();
        }
        return Optional.ofNullable(found);
    }

    /**
     * Splits on {@code ; | • newline}, {@code " / "} and {@code " or "} in one linear scan (a regex with
     * a leading {@code \s*} was quadratic on a run of spaces). Trailing empty pieces are dropped.
     */
    static List<String> segments(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            int skip = 0; // characters of the separator after i, 0 when no separator starts here
            if (c == ';' || c == '|' || c == '•' || c == '\n') {
                skip = 1;
            } else if (c == '/' && i > 0 && i + 1 < n && Character.isWhitespace(text.charAt(i - 1))
                    && Character.isWhitespace(text.charAt(i + 1))) {
                skip = 1;
            } else if (Character.isWhitespace(c) && text.regionMatches(true, i + 1, "or", 0, 2)
                    && i + 3 < n && Character.isWhitespace(text.charAt(i + 3))) {
                skip = 4;
            }
            if (skip > 0) {
                out.add(text.substring(start, i));
                start = i + skip;
                i = start - 1;
            }
        }
        out.add(text.substring(start));
        return dropTrailingEmpty(out);
    }

    /** Splits on {@code , ( )} and a dash with a space either side, in one linear scan. */
    static List<String> parts(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            boolean dash = (c == '-' || c == '–' || c == '—') && i > 0 && i + 1 < n
                    && Character.isWhitespace(text.charAt(i - 1)) && Character.isWhitespace(text.charAt(i + 1));
            if (c == ',' || c == '(' || c == ')' || dash) {
                out.add(text.substring(start, i));
                start = i + 1;
            }
        }
        out.add(text.substring(start));
        return dropTrailingEmpty(out);
    }

    private static List<String> dropTrailingEmpty(List<String> pieces) {
        int end = pieces.size();
        while (end > 0 && pieces.get(end - 1).isBlank()) {
            end--;
        }
        return pieces.subList(0, end);
    }

    private static Optional<String> resolveSegment(String segment) {
        String s = Normalizer.normalize(segment, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replace(".", "").strip();
        List<String> raw = parts(s);
        Set<String> possible = null;       // intersection of every piece of evidence
        Set<String> cityOnly = null;       // primary countries, used only when a city is all there is
        boolean otherEvidence = false;
        boolean georgia = false;
        boolean anyCity = false;
        Set<String> positive = new HashSet<>();            // evidence from names and cities, never from codes
        List<Set<String>> collidingCodes = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            String part = FILLER_WORDS.matcher(raw.get(i)).replaceAll(" ").replaceAll("\\s+", " ").strip();
            if (part.isEmpty() || REGIONS.contains(part)) {
                continue;
            }
            Set<String> evidence = null;
            boolean fromCode = false;
            City city = null;
            if (part.equals("georgia")) {
                georgia = true;
                continue;
            } else if (COUNTRY_NAMES.containsKey(part)) {
                evidence = Set.of(COUNTRY_NAMES.get(part));
            } else if (part.length() >= 2 && part.length() <= 3 && CODES.containsKey(part) && (i > 0 || part.length() == 2)) {
                Set<String> codes = CODES.get(part);
                // A two-letter state or province code means something only after a separator;
                // written first it can only be a country code.
                evidence = i > 0 ? codes : countriesOnly(part);
                fromCode = true;
                if (i > 0 && part.length() == 2 && COLLIDING.contains(part)) {
                    collidingCodes.add(evidence);
                }
            } else if (SUBDIVISION_NAMES.containsKey(part)) {
                evidence = Set.of(SUBDIVISION_NAMES.get(part));
            } else if (CITIES.containsKey(part)) {
                city = CITIES.get(part);
                evidence = city.all();
            }
            if (evidence == null || evidence.isEmpty()) {
                continue;
            }
            if (!fromCode) {
                positive.addAll(evidence);
            }
            if (city != null) {
                anyCity = true;
                if (city.primary() == null) {
                    cityOnly = Set.of(); // no dominant reading
                } else if (cityOnly == null) {
                    cityOnly = Set.of(city.primary());
                } else if (!cityOnly.contains(city.primary())) {
                    cityOnly = Set.of();
                }
            } else {
                otherEvidence = true;
            }
            possible = possible == null ? new HashSet<>(evidence) : intersect(possible, evidence);
            if (possible.isEmpty()) {
                return Optional.empty();
            }
        }
        if (possible == null) {
            return Optional.empty();
        }
        // A code that is both a state or province and a country (PE, SK, AR, CO, IL ...) is not trusted
        // alone: "Lima, PE" is not Prince Edward Island. It counts only beside a known city, state or
        // country of the same reading; otherwise the location is unknown. An empty answer for a US place
        // is harmless (USD is the default); a wrong CA or AU answer would relabel pay.
        for (Set<String> readings : collidingCodes) {
            if (intersect(positive, readings).isEmpty()) {
                return Optional.empty();
            }
        }
        if (georgia) {
            possible = intersect(possible, Set.of("US")); // Georgia is the US state only beside other US evidence
            if (possible.isEmpty()) {
                return Optional.empty();
            }
        }
        if (!otherEvidence && anyCity) {
            return cityOnly != null && cityOnly.size() == 1 ? Optional.of(cityOnly.iterator().next()) : Optional.empty();
        }
        return possible.size() == 1 ? Optional.of(possible.iterator().next()) : Optional.empty();
    }

    /** A word group naming a place: its country, and whether it is a country name (not a city or state). */
    private record Hit(String country, boolean countryName) {
    }

    static final Pattern PLACE_NOISE = Pattern.compile(
            "\\s+(?:bay area|metro area|metropolitan area|area|campus|offices?|hq|headquarters)$|^greater\\s+");
    static final Pattern REMOTE_WITHIN = Pattern.compile("\\b(?:remote|hybrid|onsite)\\s+(?:within|in)\\s+|\\bwithin\\s+");

    /**
     * Every country the location names, upper-case ISO 3166-1 alpha-2, in order of first appearance;
     * empty when it names none ("Europe", "Remote"). Unlike {@link #resolve} a location with several
     * places gives several countries: each segment ({@code ; | / or}, newline) is read on its own, first
     * with the strict segment rules, then, when those find nothing, with looser ones that also know a
     * wider list of countries and cities, "ST - City" and "Country - City" prefixes, a bare state code
     * after a comma, and a place followed by a campus or area word. A place with two readings
     * stays unresolved there. The input is never logged.
     */
    public static Set<String> resolveAll(String location) {
        Set<String> out = new LinkedHashSet<>();
        if (location == null || location.isBlank() || location.length() > MAX_LOCATION) {
            return out;
        }
        for (String segment : segments(REMOTE_WITHIN.matcher(location.toLowerCase(Locale.ROOT)).replaceAll(" "))) {
            out.addAll(segmentCountries(segment));
        }
        return out;
    }

    /** The countries one segment names: the strict reading, or when it finds none the lenient one. */
    static Set<String> segmentCountries(String segment) {
        Optional<String> strict = resolveSegment(segment);
        return strict.isPresent() ? Set.of(strict.get()) : lenientSegment(segment);
    }

    /** Whether a lower-case, accent-free, period-free word group is a country name this class knows. */
    static boolean isCountryName(String name) {
        return COUNTRY_NAMES.containsKey(name) || EXTRA_COUNTRY_NAMES.containsKey(name);
    }

    /**
     * How many leading words of {@code name} (lower case, accent-free) are a known city: all of them when
     * the whole text is one, fewer when it starts with one of up to three words ("austin domain 11"), 0 when none.
     */
    static int knownCityWords(String name) {
        String[] words = name.split(" ");
        for (int n = Math.min(3, words.length); n >= 1; n--) {
            String head = String.join(" ", java.util.Arrays.copyOf(words, n));
            if (CITIES.containsKey(head) || WORLD_CITIES.containsKey(head)) {
                return n;
            }
        }
        return 0;
    }

    private static Set<String> lenientSegment(String segment) {
        String s = Normalizer.normalize(segment, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replace(".", "").replace(':', ',').strip();
        List<String> raw = parts(s);
        Set<String> names = new LinkedHashSet<>();   // from a country name
        Set<String> places = new LinkedHashSet<>();  // from a city or a state name
        Set<String> codes = new LinkedHashSet<>();   // from a bare two-letter state code, used only alone
        for (int i = 0; i < raw.size(); i++) {
            String part = FILLER_WORDS.matcher(raw.get(i)).replaceAll(" ").replaceAll("\\s+", " ").strip();
            part = PLACE_NOISE.matcher(part).replaceAll("").strip();
            if (part.isEmpty() || REGIONS.contains(part)) {
                continue;
            }
            Hit hit = hitFor(part);
            if (hit == null && part.indexOf('-') > 0) { // "us-sf"
                for (String piece : part.split("-")) {
                    addHit(hitFor(PLACE_NOISE.matcher(piece.strip()).replaceAll("").strip()), names, places);
                }
                continue;
            }
            if (hit == null && part.length() <= 3 && SUB_CODES.containsKey(part) && (i > 0 || raw.size() > 1)) {
                codes.add(SUB_CODES.get(part));
                continue;
            }
            if (hit == null) {
                hit = prefixHit(part);
            }
            addHit(hit, names, places);
        }
        if (!names.isEmpty()) {
            return names; // an explicit country settles it: "London, Canada" is not a second country
        }
        return places.isEmpty() ? codes : places;
    }

    private static void addHit(Hit hit, Set<String> names, Set<String> places) {
        if (hit != null) {
            (hit.countryName() ? names : places).add(hit.country());
        }
    }

    /** The whole text is one known place. */
    private static Hit hitFor(String name) {
        String country = COUNTRY_NAMES.get(name);
        if (country == null) {
            country = EXTRA_COUNTRY_NAMES.get(name);
        }
        if (country != null) {
            return new Hit(country, true);
        }
        country = SUBDIVISION_NAMES.get(name);
        if (country == null) {
            City city = CITIES.get(name);
            country = city != null ? city.primary() : null;
        }
        if (country == null) {
            country = WORLD_CITIES.get(name);
        }
        return country == null ? null : new Hit(country, false);
    }

    /** The text starts with a known place of up to three words: "austin domain 11" is Austin. */
    private static Hit prefixHit(String part) {
        String[] words = part.split(" ");
        for (int n = Math.min(3, words.length - 1); n >= 1; n--) {
            Hit hit = hitFor(String.join(" ", java.util.Arrays.copyOf(words, n)));
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    private static Set<String> countriesOnly(String code) {
        Set<String> out = new HashSet<>();
        for (String c : CODES.get(code)) {
            if (COUNTRY_NAMES.containsValue(c) && c.equalsIgnoreCase(code) || (code.equals("uk") && c.equals("GB"))) {
                out.add(c);
            }
        }
        return out;
    }

    private static Set<String> intersect(Set<String> a, Set<String> b) {
        Set<String> out = new HashSet<>(a);
        out.retainAll(b);
        return out;
    }
}
