package design.seekfolio.ingest;

import java.util.regex.Pattern;

/**
 * Whether a role is listed only outside the US: the {@code ABROAD} and {@code US} patterns
 * and the rule {@code ABROAD && !US} from live.js, copied verbatim.
 *
 * <p>live.js also ORs in a per-job {@code foreign} flag, but only its Workday adapter sets it
 * and that adapter is not ported, so the rule here is the location test alone.
 *
 * <p>{@code CASE_INSENSITIVE} alone folds ASCII only; {@code UNICODE_CASE} is what lets
 * "SÃO PAULO" match {@code s[aã]o paulo} as JS's {@code /i} does.
 */
final class LocationClassifier {

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final Pattern ABROAD = Pattern.compile(
            "london|vancouver|toronto|montreal|canada|tel aviv|israel|stockholm|sweden|dublin|ireland|paris|france|berlin|germany|amsterdam|tokyo|japan|singapore|sydney|australia|india|bangalore|bengaluru|mexico|brazil|s[aã]o paulo|united kingdom|\\bUK\\b|europe|emea|apac",
            FLAGS);

    private static final Pattern US = Pattern.compile(
            "united states|california|illinois|washington|texas|colorado|georgia|massachusetts|\\bUSA?\\b|, ?(AL|AZ|CA|CO|CT|DC|FL|GA|IL|MA|MD|MI|MN|NC|NJ|NY|OH|OR|PA|TN|TX|UT|VA|WA)\\b|new york|san francisco|seattle|los angeles|chicago|boston|austin",
            FLAGS);

    private LocationClassifier() {
    }

    /** A missing location is not foreign. */
    static boolean isForeignOnly(String location) {
        if (location == null) {
            return false;
        }
        return ABROAD.matcher(location).find() && !US.matcher(location).find();
    }
}
