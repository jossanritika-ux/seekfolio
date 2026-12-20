package design.seekfolio.ingest;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import design.seekfolio.jobs.Place;

/**
 * The structured places of a job, from its location text: country, then state or province, then city.
 * It reads the location the way {@link CountryResolver#resolveAll} does (the same segments, the same
 * country for each), so the countries of the places are exactly the job's countries.
 *
 * <p>Within a segment, comma- and dash-separated parts are classified: a country name is skipped (the
 * country is already known), a US state or Canadian province (full name, or a two-letter code beside
 * other parts) is the region, and the first city is the city: a known one, or any words that stand
 * right before a region or country part ("Springfield, IL"). A known US or Canadian city gives its
 * region when none is written ("Seattle" is Washington). Workplace words never reach the city. A
 * segment whose country is known but that names no region or city is a place with the country only;
 * a segment that names several countries gives each of them as such. A country-only place is dropped
 * when a more specific place of the same country is present. Regions are known for the US and Canada
 * only; elsewhere the region stays {@code null}. The input is never logged.
 */
public final class PlaceResolver {

    /** Region code to full English name: US states and DC, Canadian provinces and territories. */
    private static final Map<String, String> US_REGIONS = new LinkedHashMap<>();
    private static final Map<String, String> CA_REGIONS = new LinkedHashMap<>();
    /** Lower-case full name or alias to region code. */
    private static final Map<String, String> US_NAMES = new HashMap<>();
    private static final Map<String, String> CA_NAMES = new HashMap<>();
    /** A known city (lower case, no accents) to the code of the one region it is in. */
    private static final Map<String, String> CITY_REGION = new HashMap<>();

    private static final Pattern WORKPLACE_WORDS = Pattern.compile(
            "(?i)(?<![\\p{L}\\p{N}])(?:campus|hq|headquarters|offices?|remote|hybrid|onsite|on-site)(?![\\p{L}\\p{N}])");
    private static final Pattern REMOTE_WITHIN = Pattern.compile(CountryResolver.REMOTE_WITHIN.pattern(), Pattern.CASE_INSENSITIVE);
    /** Filler text, never a city ("Remote - US: Select locations"). */
    private static final Pattern NOT_A_CITY = Pattern.compile(
            "\\b(?:select|locations?|various|multiple|other|anywhere|flexible|based|worldwide|nationwide|global)\\b");

    private static void us(String code, String name, String... aliases) {
        US_REGIONS.put(code, name);
        US_NAMES.put(name.toLowerCase(Locale.ROOT), code);
        for (String alias : aliases) {
            US_NAMES.put(alias, code);
        }
    }

    private static void ca(String code, String name, String... aliases) {
        CA_REGIONS.put(code, name);
        CA_NAMES.put(name.toLowerCase(Locale.ROOT), code);
        for (String alias : aliases) {
            CA_NAMES.put(alias, code);
        }
    }

    private static void citiesIn(String code, String... cities) {
        for (String city : cities) {
            CITY_REGION.put(city, code);
        }
    }

    static {
        us("AL", "Alabama"); us("AK", "Alaska"); us("AZ", "Arizona"); us("AR", "Arkansas"); us("CA", "California");
        us("CO", "Colorado"); us("CT", "Connecticut"); us("DE", "Delaware"); us("FL", "Florida"); us("GA", "Georgia");
        us("HI", "Hawaii"); us("ID", "Idaho"); us("IL", "Illinois"); us("IN", "Indiana"); us("IA", "Iowa");
        us("KS", "Kansas"); us("KY", "Kentucky"); us("LA", "Louisiana"); us("ME", "Maine"); us("MD", "Maryland");
        us("MA", "Massachusetts"); us("MI", "Michigan"); us("MN", "Minnesota"); us("MS", "Mississippi");
        us("MO", "Missouri"); us("MT", "Montana"); us("NE", "Nebraska"); us("NV", "Nevada");
        us("NH", "New Hampshire"); us("NJ", "New Jersey"); us("NM", "New Mexico"); us("NY", "New York");
        us("NC", "North Carolina"); us("ND", "North Dakota"); us("OH", "Ohio"); us("OK", "Oklahoma");
        us("OR", "Oregon"); us("PA", "Pennsylvania"); us("RI", "Rhode Island"); us("SC", "South Carolina");
        us("SD", "South Dakota"); us("TN", "Tennessee"); us("TX", "Texas"); us("UT", "Utah"); us("VT", "Vermont");
        us("VA", "Virginia"); us("WA", "Washington"); us("WV", "West Virginia"); us("WI", "Wisconsin");
        us("WY", "Wyoming"); us("DC", "District of Columbia");

        ca("AB", "Alberta"); ca("BC", "British Columbia"); ca("MB", "Manitoba"); ca("NB", "New Brunswick");
        ca("NL", "Newfoundland and Labrador", "newfoundland"); ca("NS", "Nova Scotia");
        ca("NT", "Northwest Territories"); ca("NU", "Nunavut"); ca("ON", "Ontario");
        ca("PE", "Prince Edward Island"); ca("QC", "Quebec", "pq"); ca("SK", "Saskatchewan");
        ca("YT", "Yukon", "yukon territory");

        citiesIn("NY", "new york city", "nyc", "brooklyn");
        citiesIn("CA", "san francisco", "sf", "los angeles", "san diego", "san jose", "palo alto", "mountain view",
                "menlo park", "redwood city", "sunnyvale", "cupertino", "sacramento", "oakland", "santa clara",
                "irvine", "san mateo", "santa monica");
        citiesIn("WA", "seattle");
        citiesIn("IL", "chicago");
        citiesIn("MA", "boston");
        citiesIn("TX", "austin", "dallas", "houston");
        citiesIn("CO", "denver", "boulder");
        citiesIn("GA", "atlanta");
        citiesIn("OR", "portland");
        citiesIn("FL", "miami", "orlando", "tampa");
        citiesIn("PA", "philadelphia", "pittsburgh");
        citiesIn("AZ", "phoenix", "tucson");
        citiesIn("MN", "minneapolis");
        citiesIn("UT", "salt lake city");
        citiesIn("NC", "raleigh", "charlotte", "durham");
        citiesIn("MI", "detroit");
        citiesIn("TN", "nashville");
        citiesIn("OH", "columbus");
        citiesIn("MD", "baltimore");
        citiesIn("NV", "las vegas");
        citiesIn("ID", "boise");
        citiesIn("IN", "indianapolis");
        citiesIn("MO", "kansas city", "st louis");
        citiesIn("LA", "new orleans", "baton rouge");
        citiesIn("NE", "omaha");
        citiesIn("AR", "little rock");
        citiesIn("AL", "huntsville");
        citiesIn("MT", "bozeman", "missoula", "billings");
        citiesIn("DC", "washington dc", "washington d c");
        citiesIn("ON", "toronto", "ottawa", "mississauga", "kitchener", "waterloo");
        citiesIn("QC", "montreal", "quebec city");
        citiesIn("AB", "calgary", "edmonton");
        citiesIn("MB", "winnipeg");
        citiesIn("NS", "halifax");
        citiesIn("BC", "vancouver", "victoria");
        citiesIn("SK", "saskatoon", "regina");
    }

    private PlaceResolver() {
    }

    /** The places the location names, deduplicated, in order of first appearance; empty when it names none. */
    public static List<Place> resolvePlaces(String location) {
        if (location == null || location.isBlank() || location.length() > CountryResolver.MAX_LOCATION) {
            return List.of();
        }
        Map<String, Place> found = new LinkedHashMap<>(); // keyed case-insensitively
        for (String segment : CountryResolver.segments(REMOTE_WITHIN.matcher(location).replaceAll(" "))) {
            Set<String> countries = CountryResolver.segmentCountries(segment);
            if (countries.size() == 1) {
                add(found, segmentPlace(segment, countries.iterator().next()));
            } else {
                countries.forEach(country -> add(found, new Place(country, null, null)));
            }
        }
        // A country-only place says nothing that the specific places of that country do not.
        Set<String> specific = new HashSet<>();
        found.values().stream().filter(p -> p.region() != null || p.city() != null).forEach(p -> specific.add(p.country()));
        return found.values().stream()
                .filter(p -> p.region() != null || p.city() != null || !specific.contains(p.country()))
                .toList();
    }

    private static void add(Map<String, Place> found, Place place) {
        found.putIfAbsent((place.country() + '|' + place.region() + '|' + place.city()).toLowerCase(Locale.ROOT), place);
    }

    private static Place segmentPlace(String segment, String country) {
        List<String> shown = new ArrayList<>(); // each part as written, without workplace words
        List<String> keys = new ArrayList<>();  // the same, lower case without accents or periods
        for (String part : CountryResolver.parts(segment.replace(':', ','))) {
            String text = WORKPLACE_WORDS.matcher(part).replaceAll(" ").replaceAll("\\s+", " ").strip();
            shown.add(text);
            keys.add(key(text));
        }
        // "Washington, D.C." is one city, not a state and a code.
        for (int i = 0; i + 1 < keys.size(); i++) {
            if (keys.get(i).equals("washington") && keys.get(i + 1).equals("dc")) {
                keys.set(i, "washington dc");
                keys.remove(i + 1);
                shown.remove(i + 1);
            }
        }
        Map<String, String> codeNames = "US".equals(country) ? US_REGIONS : "CA".equals(country) ? CA_REGIONS : Map.of();
        Map<String, String> names = "US".equals(country) ? US_NAMES : "CA".equals(country) ? CA_NAMES : Map.of();

        String region = null;
        String city = null;
        String cityKey = null;
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            if (key.isEmpty() || CountryResolver.isCountryName(key)) {
                continue;
            }
            String code = regionCode(key, i, keys.size(), names, codeNames);
            // "New York, NY": a state's name right before that state's code is the city.
            boolean cityNamedLikeItsState = code != null && key.length() > 2 && i + 1 < keys.size()
                    && keys.get(i + 1).length() == 2
                    && code.equals(regionCode(keys.get(i + 1), i + 1, keys.size(), names, codeNames));
            if (code != null && !cityNamedLikeItsState) {
                if (region == null) {
                    region = codeNames.get(code);
                }
            } else if (city == null) {
                city = cityIn(shown.get(i), key, i, keys, names, codeNames);
                cityKey = city == null ? null : key;
            }
        }
        if (region == null && cityKey != null) {
            String code = CITY_REGION.get(withoutAreaWords(cityKey));
            if (code != null && codeNames.containsKey(code)) {
                region = codeNames.get(code);
            }
        }
        return new Place(country, region, city);
    }

    /** The region code the part names ("washington", "wa"), or {@code null}. */
    private static String regionCode(String key, int index, int count, Map<String, String> names,
            Map<String, String> codeNames) {
        if (names.containsKey(key)) {
            return names.get(key);
        }
        // A bare two-letter code means a state or province only beside other parts.
        String upper = key.toUpperCase(Locale.ROOT);
        return key.length() == 2 && (index > 0 || count > 1) && codeNames.containsKey(upper) ? upper : null;
    }

    /** The city this part names, as written, or {@code null} when it is not one. */
    private static String cityIn(String shown, String key, int index, List<String> keys, Map<String, String> names,
            Map<String, String> codeNames) {
        if (NOT_A_CITY.matcher(key).find()) {
            return null;
        }
        String bare = withoutAreaWords(key);
        int known = CountryResolver.knownCityWords(bare);
        if (known > 0) {
            if (known == bare.split(" ").length) {
                return shown;
            }
            String[] written = shown.split(" "); // "Austin Domain 11" is Austin
            return String.join(" ", Arrays.copyOf(written, Math.min(known, written.length)));
        }
        // An unknown place is a city when a region or country follows it: "Springfield, IL".
        if (index + 1 < keys.size()) {
            String next = keys.get(index + 1);
            if (CountryResolver.isCountryName(next) || regionCode(next, index + 1, keys.size(), names, codeNames) != null) {
                return shown.isEmpty() ? null : shown;
            }
        }
        return null;
    }

    /** {@code "san francisco bay area"} to {@code "san francisco"}. */
    private static String withoutAreaWords(String key) {
        return CountryResolver.PLACE_NOISE.matcher(key).replaceAll("").strip();
    }

    private static String key(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replace(".", "").replaceAll("\\s+", " ").strip();
    }
}
