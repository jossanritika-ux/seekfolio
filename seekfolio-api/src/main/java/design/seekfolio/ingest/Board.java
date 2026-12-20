package design.seekfolio.ingest;

import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * One job board to crawl: a source system, the board's token there, and the company name shown.
 *
 * <p>Boards are configuration ({@code seekfolio.ingest.boards}). The token goes into request
 * URLs, so it is held to the same character set as a posting id and a bad entry stops the
 * application at start-up rather than steering a request somewhere else.
 *
 * <p>A Workday board also needs the three parts of its career-site address, held in
 * {@link Workday}. Each must match {@link #WORKDAY_PART}; a failure names the board, never the value.
 *
 * @param provider {@code greenhouse}, {@code ashby}, {@code lever} or {@code workday}
 * @param token    the board's id at the provider, e.g. {@code figma}
 * @param company  the company name shown on its postings
 * @param workday  where a Workday board lives; required for {@code workday}, {@code null} for the rest
 * @param logoDomain the company's website host, e.g. {@code figma.com}, from which the frontend draws its
 *                   logo; optional, {@code null} when not configured. Held to {@link #LOGO_DOMAIN}
 */
public record Board(String provider, String token, String company, Workday workday, String logoDomain) {

    /**
     * The address parts of a Workday career site: {@code https://<host>.myworkdayjobs.com/wday/cxs/<tenant>/<site>}.
     *
     * @param host   the site's host label before {@code .myworkdayjobs.com}, e.g. {@code salesforce.wd12}
     * @param tenant the tenant, e.g. {@code salesforce}
     * @param site   the career site's name, e.g. {@code External_Career_Site}
     */
    public record Workday(String host, String tenant, String site) {
    }

    /** What each address part of a Workday board may be; it becomes part of a request URL. */
    public static final Pattern WORKDAY_PART = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    /** The characters an id may have when it becomes part of a URL. */
    public static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    /** A lower-case host name of at least two labels, e.g. {@code figma.com}; no scheme, port, path or userinfo. */
    public static final Pattern LOGO_DOMAIN = Pattern.compile(
            "^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

    private static final Set<String> PROVIDERS = Set.of("greenhouse", "ashby", "lever", "workday");

    @ConstructorBinding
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
        if ("workday".equals(provider)) {
            if (workday == null) {
                throw new IllegalArgumentException("workday board " + token + " needs host, tenant and site");
            }
            requirePart(token, "host", workday.host());
            requirePart(token, "tenant", workday.tenant());
            requirePart(token, "site", workday.site());
        } else if (workday != null) {
            throw new IllegalArgumentException("board " + token + " is not a workday board but has workday settings");
        }
        if (logoDomain != null && logoDomain.isEmpty()) {
            logoDomain = null;
        }
        if (logoDomain != null && !LOGO_DOMAIN.matcher(logoDomain).matches()) {
            throw new IllegalArgumentException("board " + token + " has an invalid logoDomain");
        }
    }

    /** A board with no logo domain. */
    public Board(String provider, String token, String company, Workday workday) {
        this(provider, token, company, workday, null);
    }

    /** A board that needs no address beyond its token. */
    public Board(String provider, String token, String company) {
        this(provider, token, company, null, null);
    }

    private static void requirePart(String token, String name, String value) {
        if (value == null || !WORKDAY_PART.matcher(value).matches()) {
            throw new IllegalArgumentException("workday board " + token + " has an invalid " + name);
        }
    }

    /** The board-level source stamped on its postings, e.g. {@code greenhouse:figma}. */
    public String source() {
        return provider + ":" + token;
    }
}
