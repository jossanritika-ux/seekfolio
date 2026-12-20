package design.seekfolio.jobs;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * The canonical representation of one job posting.
 *
 * <p>{@code id} is the string the site already uses — {@code gh-<token>-<id>},
 * {@code as-<token>-<id>}, {@code lv-<token>-<id>}. Users' {@code localStorage}
 * keys off it, so it is data, not a generated surrogate, and must stay
 * byte-identical to what {@code live.js} produces today.
 *
 * <p>{@code descriptionText} is untrusted source text with HTML stripped. It is
 * plain text everywhere, never markup, and never reaches a log.
 *
 * @param source           one board, formatted {@code "<provider>:<boardToken>"},
 *                         e.g. {@code "greenhouse:lyft"} — see {@link JobRepository}
 * @param workplace        on-site / hybrid / remote, as normalized from the source
 * @param foreignOnly      role listed only outside the US
 * @param country          ISO 3166-1 alpha-2 country of the posting, upper case, or {@code null}
 *                         when the posting names no single country; decides what a bare
 *                         {@code $} means in its pay
 * @param countries        every country the posting's location names, upper case, sorted, never
 *                         {@code null} (empty when it names none); contains {@code country} when that is set
 * @param places           the structured places of the posting (country, region, city), in the order the
 *                         location names them, never {@code null} (empty when unknown); its countries are
 *                         {@code countries}
 * @param postedPrecision  how much of {@code postedAt} the source actually gave
 * @param url              {@code https://...} or the empty string, never another scheme
 * @param salary           {@code null} when the posting stated no range; otherwise min, max,
 *                         currency and pay period, all four of which are hashed
 * @param sourceUpdatedAt  the source's own last-modified stamp, read from the list
 *                         response; gates the detail <em>fetch</em> (spec §5.1).
 *                         {@code null} where a source supplies no such stamp, which
 *                         degrades that source to fetching detail every crawl
 * @param contentHash      see {@link #contentHashOf}; gates the <em>write</em>
 * @param closedAt         {@code null} while the posting is still open
 */
public record Job(
        String id,
        String source,
        String sourceJobId,
        String company,
        String title,
        String location,
        String workplace,
        boolean foreignOnly,
        String country,
        List<String> countries,
        List<Place> places,
        Instant postedAt,
        PostedPrecision postedPrecision,
        String url,
        String descriptionText,
        Salary salary,
        Instant sourceUpdatedAt,
        String contentHash,
        Instant firstSeenAt,
        Instant lastSeenAt,
        Instant closedAt) {

    /**
     * Separates fields in the hashed form. {@code US} (unit separator) cannot
     * occur in normalized posting text, so no field can be mistaken for part of
     * its neighbour — company {@code "Acme"} with title {@code "Staff"} and
     * company {@code "AcmeStaff"} with an empty title both concatenate to
     * {@code "AcmeStaff"} and would collide without it.
     */
    private static final char FIELD_SEPARATOR = '\u001f';

    /** Distinguishes an absent field from one that is present and empty. */
    private static final String NULL_MARKER = "\u0000null";

    /**
     * Builds a job with its {@code contentHash} computed from its content. This
     * is the only way ingestion should construct one: the hash is derived, not
     * supplied.
     *
     * <p>Every instant is truncated to microseconds first. PostgreSQL
     * {@code timestamptz} holds microseconds, and the hash covers the instant's
     * string form, so a nanosecond input would be stored as a row that no longer
     * re-hashes to its own stored hash.
     */
    public static Job of(
            String id,
            String source,
            String sourceJobId,
            String company,
            String title,
            String location,
            String workplace,
            boolean foreignOnly,
            String country,
            Instant postedAt,
            PostedPrecision postedPrecision,
            String url,
            String descriptionText,
            Salary salary,
            Instant sourceUpdatedAt,
            Instant firstSeenAt,
            Instant lastSeenAt,
            Instant closedAt) {
        return of(id, source, sourceJobId, company, title, location, workplace, foreignOnly, country, List.of(),
                postedAt, postedPrecision, url, descriptionText, salary, sourceUpdatedAt, firstSeenAt, lastSeenAt,
                closedAt);
    }

    /**
     * As above, with every country the location names. {@code countries} is normalised here (upper
     * case, deduplicated, sorted, {@code country} added when set) so equal content always hashes
     * and stores the same.
     */
    public static Job of(
            String id,
            String source,
            String sourceJobId,
            String company,
            String title,
            String location,
            String workplace,
            boolean foreignOnly,
            String country,
            List<String> countries,
            Instant postedAt,
            PostedPrecision postedPrecision,
            String url,
            String descriptionText,
            Salary salary,
            Instant sourceUpdatedAt,
            Instant firstSeenAt,
            Instant lastSeenAt,
            Instant closedAt) {
        return of(id, source, sourceJobId, company, title, location, workplace, foreignOnly, country, countries,
                List.of(), postedAt, postedPrecision, url, descriptionText, salary, sourceUpdatedAt, firstSeenAt,
                lastSeenAt, closedAt);
    }

    /**
     * As above, with the structured places too. {@code places} is deduplicated here, keeping its order
     * (the resolver's order is stable), so equal content always hashes and stores the same.
     */
    public static Job of(
            String id,
            String source,
            String sourceJobId,
            String company,
            String title,
            String location,
            String workplace,
            boolean foreignOnly,
            String country,
            List<String> countries,
            List<Place> places,
            Instant postedAt,
            PostedPrecision postedPrecision,
            String url,
            String descriptionText,
            Salary salary,
            Instant sourceUpdatedAt,
            Instant firstSeenAt,
            Instant lastSeenAt,
            Instant closedAt) {
        Instant postedAtMicros = micros(postedAt);
        List<String> allCountries = normalised(country, countries);
        List<Place> allPlaces = places == null ? List.of() : places.stream().distinct().toList();
        return new Job(
                id, source, sourceJobId, company, title, location, workplace, foreignOnly,
                country, allCountries, allPlaces, postedAtMicros, postedPrecision, url, descriptionText, salary,
                micros(sourceUpdatedAt),
                contentHashOf(company, title, location, workplace, foreignOnly, country, allCountries, allPlaces,
                        postedAtMicros, postedPrecision, url, descriptionText, salary),
                micros(firstSeenAt), micros(lastSeenAt), micros(closedAt));
    }

    private static List<String> normalised(String country, List<String> countries) {
        TreeSet<String> all = new TreeSet<>();
        if (country != null) {
            all.add(country);
        }
        if (countries != null) {
            countries.forEach(c -> all.add(c.toUpperCase(Locale.ROOT)));
        }
        return List.copyOf(all);
    }

    private static Instant micros(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * SHA-256 hex digest over the fields whose change means the posting genuinely
     * changed.
     *
     * <p>The coverage rule is an invariant, not a list to be maintained by hand:
     * <strong>the hash covers every column except the lifecycle timestamps
     * ({@code first_seen_at}, {@code last_seen_at}, {@code closed_at}) and
     * {@code source_updated_at}.</strong> A new column is hashed unless it is one
     * of those. The identity columns {@code id}, {@code source} and
     * {@code source_job_id} sit outside the rule entirely: they are what a row
     * <em>is</em>, not what it says, and a change to any of them is a different
     * posting rather than a changed one.
     *
     * <p>The four exclusions are excluded for two distinct reasons.
     *
     * <p>The lifecycle timestamps are ours, not the source's. Every crawl re-sees
     * every open posting and stamps it; if that stamp fed the hash, the hash would
     * differ on every crawl and the upsert would rewrite every row instead of
     * skipping the unchanged ones. The no-op write is the reason this column
     * exists.
     *
     * <p>{@code sourceUpdatedAt} is a different gate on a different decision:
     * it decides whether to <em>fetch</em> a posting's detail, this hash decides
     * whether to <em>write</em> the row. A source that touches its own stamp
     * without changing anything users see must still produce no write.
     *
     * <p>Everything else is hashed because the UI reads it. {@code postedAt} and
     * {@code postedPrecision} drive the 24-hour window, so a corrected date behind
     * an unchanged hash would have the UI assert a time the source has already
     * retracted. {@code foreignOnly} drives filtering, so a posting that flips
     * would keep showing as US-eligible. {@code country} is hashed because it decides which
     * currency a bare {@code $} in the pay means, so a corrected country must rewrite the row. {@code countries} is hashed
     * (sorted, comma-joined) because the Country filter reads it; {@code places} is hashed
     * (each place's country, region and city, in order) because the State/region and City filters read it.
     * A salary is hashed as its two amounts
     * (scale-2 plain text, so {@code 22.5} and {@code 22.50} agree), its currency
     * and its period: the same numbers per month instead of per year are different
     * pay.
     */
    public static String contentHashOf(
            String company,
            String title,
            String location,
            String workplace,
            boolean foreignOnly,
            String country,
            List<String> countries,
            List<Place> places,
            Instant postedAt,
            PostedPrecision postedPrecision,
            String url,
            String descriptionText,
            Salary salary) {
        StringBuilder canonical = new StringBuilder();
        append(canonical, company);
        append(canonical, title);
        append(canonical, location);
        append(canonical, workplace);
        append(canonical, Boolean.toString(foreignOnly));
        append(canonical, country);
        append(canonical, String.join(",", countries));
        append(canonical, Integer.toString(places.size()));
        for (Place place : places) {
            append(canonical, place.country());
            append(canonical, place.region());
            append(canonical, place.city());
        }
        append(canonical, postedAt == null ? null : postedAt.toString());
        append(canonical, postedPrecision == null ? null : postedPrecision.name());
        append(canonical, url);
        append(canonical, descriptionText);
        if (salary == null) {
            append(canonical, null);
        } else {
            // Salary canonicalises amounts to scale 2, so equal pay is equal text.
            append(canonical, salary.min().toPlainString());
            append(canonical, salary.max().toPlainString());
            append(canonical, salary.currency());
            append(canonical, salary.period().name());
        }

        return sha256Hex(canonical.toString());
    }

    private static void append(StringBuilder canonical, String value) {
        canonical.append(value == null ? NULL_MARKER : value).append(FIELD_SEPARATOR);
    }

    private static String sha256Hex(String canonical) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is mandated by the platform; its absence is not recoverable.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
