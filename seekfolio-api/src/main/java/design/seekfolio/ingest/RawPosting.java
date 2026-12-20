package design.seekfolio.ingest;

import java.time.Instant;

import design.seekfolio.jobs.Salary;

/**
 * One posting as a source adapter hands it over, before normalization.
 *
 * <p>Everything here is untrusted source data. The adapter builds {@code id} in the
 * legacy format ({@code gh-figma-4512003}) and the normalizer copies it through
 * unchanged, because users' {@code localStorage} keys off it.
 *
 * @param source          one board, {@code "<provider>:<boardToken>"}, e.g. {@code greenhouse:figma}
 * @param postedRaw       the source's posted time as text: an ISO-8601 date-time with an offset, an
 *                        ISO date or date-time without one, or epoch milliseconds as digits
 * @param descriptionPlain the description as the source's own plain text, used verbatim when
 *                        non-empty (live.js: {@code j.descriptionPlain || toText(j.descriptionHtml)}).
 *                        Plain text must not go through the HTML clean-up, which would collapse
 *                        blank lines the frontend shows; Lever's text is composed this way
 * @param descriptionHtml the description as real HTML, read only when there is no plain text (already entity-decoded once where a source
 *                        ships it escaped)
 * @param statedSalary    a range the source stated in a structured field, or {@code null}
 * @param sourceUpdatedAt the source's own last-modified stamp, or {@code null}; copied through
 * @param country         ISO 3166-1 alpha-2 country from a structured field of the payload, or
 *                        {@code null}. Two letters (any case) are normalised to upper case and "UK"
 *                        becomes "GB"; anything else is treated as absent. When absent the
 *                        normalizer reads the country from the location text
 * @param rawPayload      the JSON text of the posting object(s) the adapter used, kept for later
 *                        re-parsing; not part of the content hash and never copied into a {@code Job}.
 *                        {@link #MAX_RAW_PAYLOAD} characters at most, otherwise {@code ""}
 * @param foreignHint     the source itself says the job is outside the United States (Workday's
 *                        country descriptor); the normalizer marks the job foreign even when the
 *                        location text alone would not
 */
public record RawPosting(
        String id,
        String source,
        String sourceJobId,
        String company,
        String title,
        String location,
        String workplace,
        String postedRaw,
        String url,
        String descriptionPlain,
        String descriptionHtml,
        Salary statedSalary,
        Instant sourceUpdatedAt,
        String country,
        String rawPayload,
        boolean foreignHint) {

    /** A posting with no hint from the source that it is abroad. */
    public RawPosting(String id, String source, String sourceJobId, String company, String title, String location,
            String workplace, String postedRaw, String url, String descriptionPlain, String descriptionHtml,
            Salary statedSalary, Instant sourceUpdatedAt, String country, String rawPayload) {
        this(id, source, sourceJobId, company, title, location, workplace, postedRaw, url, descriptionPlain,
                descriptionHtml, statedSalary, sourceUpdatedAt, country, rawPayload, false);
    }

    /** Longest payload kept; a larger one is stored as {@code ""} rather than as a broken document. */
    public static final int MAX_RAW_PAYLOAD = 200_000;
}
