package design.seekfolio.ingest;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * One job board to crawl: a source system, the board's token there, and the company name shown.
 *
 * <p>Boards are configuration ({@code seekfolio.ingest.boards}). The token goes into request
 * URLs, so it is held to the same character set as a posting id and a bad entry stops the
 * application at start-up rather than steering a request somewhere else.
 *
 * @param provider {@code greenhouse}, {@code ashby}, {@code lever} (or {@code workday}, later)
 * @param token    the board's id at the provider, e.g. {@code figma}
 * @param company  the company name shown on its postings
 */
public record Board(String provider, String token, String company) {

    /** The characters an id may have when it becomes part of a URL. */
    public static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    private static final Set<String> PROVIDERS = Set.of("greenhouse", "ashby", "lever", "workday");

    public Board {
        if (provider == null || !PROVIDERS.contains(provider)) {
            throw new IllegalArgumentException("unknown board provider");
        }
        if (token == null || !SAFE_ID.matcher(token).matches()) {
            throw new IllegalArgumentException("board token must match " + SAFE_ID.pattern());
        }
        if (company == null || company.isBlank()) {
            throw new IllegalArgumentException("board company must not be blank");
        }
    }

    /** The board-level source stamped on its postings, e.g. {@code greenhouse:figma}. */
    public String source() {
        return provider + ":" + token;
    }
}
