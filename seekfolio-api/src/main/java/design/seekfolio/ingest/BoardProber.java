package design.seekfolio.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.shared.JacksonConfig;

/**
 * Finds out whether a company has a job board at Greenhouse, Ashby, Lever or (only from an explicit address)
 * Workday, and records what it finds in the registry.
 *
 * <p>One polite request per provider, always a small {@link PoliteHttpClient.ResponseKind#DETAIL answer}, and
 * only to the provider's own host: the URL is a fixed host plus a token held to {@link Board#SAFE_ID}. A hit is
 * added as {@code NEW}; a company that is on none of them is remembered for {@link #MISS_MEMORY} and not asked
 * about again. A company one of whose boards is {@code DO_NOT_COLLECT} is never probed. Nothing here logs: a
 * company name or token never leaves the method.
 */
public class BoardProber {

    /** How long a company found on none of the providers is left alone. */
    public static final Duration MISS_MEMORY = Duration.ofDays(30);

    static final String GREENHOUSE_HOST = "boards-api.greenhouse.io";
    static final String ASHBY_HOST = "api.ashbyhq.com";
    static final String LEVER_HOST = "api.lever.co";
    static final String WORKDAY_SUFFIX = ".myworkdayjobs.com";

    /** The hosts a probe may contact without a Workday address. */
    static final Set<String> PROVIDER_HOSTS = Set.of(GREENHOUSE_HOST, ASHBY_HOST, LEVER_HOST);

    private static final ObjectMapper JSON = JacksonConfig.hardenedMapper();
    private static final List<String> ORDER = List.of("greenhouse", "ashby", "lever", "workday");

    /** What a probe of one company came to. */
    public enum Outcome {
        /** A board was found and added as {@code NEW}. */
        HIT,
        /** Every provider asked answered that there is no such board; the company is remembered as a miss. */
        MISS,
        /** Some provider could not be asked or did not answer; nothing is remembered, so a later run tries again. */
        UNKNOWN,
        /** The company was a miss within the last 30 days. */
        SKIPPED_RECENT_MISS,
        /** An employer asked not to be collected; nothing was asked. */
        SKIPPED_TAKEDOWN,
        /** The board it would have found is already in the registry. */
        KNOWN
    }

    /** The outcome, and the board added when it was a hit. */
    public record Result(Outcome outcome, Board board) {
    }

    /**
     * A guess at where a company's board is: a bare token (tried at Greenhouse, Ashby and Lever),
     * {@code provider:token}, or {@code workday:host/tenant/site}.
     *
     * @param provider {@code null} for a bare token
     * @param token    the board token; a Workday board's tenant
     * @param workday  the address of a Workday board, else {@code null}
     */
    public record Hint(String provider, String token, Board.Workday workday) {

        /** The hint in this text, or empty when any part of it is not allowed. */
        public static Optional<Hint> parse(String text) {
            if (text == null) {
                return Optional.empty();
            }
            String t = text.strip();
            int colon = t.indexOf(':');
            if (colon < 0) {
                return Board.SAFE_ID.matcher(t).matches() ? Optional.of(new Hint(null, t, null)) : Optional.empty();
            }
            String provider = t.substring(0, colon).toLowerCase(Locale.ROOT);
            String rest = t.substring(colon + 1);
            if (provider.equals("workday")) {
                String[] parts = rest.split("/", -1);
                if (parts.length != 3 || !(part(parts[0]) && part(parts[1]) && part(parts[2]))
                        || !Board.SAFE_ID.matcher(parts[1]).matches()) {
                    return Optional.empty();
                }
                return Optional.of(new Hint("workday", parts[1], new Board.Workday(parts[0], parts[1], parts[2])));
            }
            if (!Set.of("greenhouse", "ashby", "lever").contains(provider) || !Board.SAFE_ID.matcher(rest).matches()) {
                return Optional.empty();
            }
            return Optional.of(new Hint(provider, rest, null));
        }

        private static boolean part(String value) {
            return Board.WORKDAY_PART.matcher(value).matches() && !value.startsWith(".") && !value.contains("..");
        }
    }

    private final PoliteHttpClient http;
    private final BoardRegistry registry;
    private final ProbeMisses misses;
    private final Clock clock;

    public BoardProber(PoliteHttpClient http, BoardRegistry registry, ProbeMisses misses, Clock clock) {
        this.http = http;
        this.registry = registry;
        this.misses = misses;
        this.clock = clock;
    }

    /** The hosts a probe of boards with these hints may contact: the three providers and any Workday host asked for. */
    public static Set<String> hostsFor(Collection<Hint> hints) {
        Set<String> hosts = new TreeSet<>(PROVIDER_HOSTS);
        for (Hint hint : hints) {
            if (hint.workday() != null) {
                hosts.add(hint.workday().host().toLowerCase(Locale.ROOT) + WORKDAY_SUFFIX);
            }
        }
        return hosts;
    }

    /**
     * The board found for this company, added as {@code NEW}; empty when none was found, one is already known,
     * the company was a recent miss or an employer asked not to be collected.
     *
     * @param tokenGuesses bare tokens, {@code provider:token} or {@code workday:host/tenant/site}; one that is
     *                     not allowed is dropped, and with none left the company name is the guess
     */
    public Optional<Board> probe(String company, List<String> tokenGuesses) {
        return Optional.ofNullable(probeDetailed(company, tokenGuesses).board());
    }

    /** As {@link #probe}, saying what happened. */
    public Result probeDetailed(String company, List<String> tokenGuesses) {
        String name = company == null ? "" : company.strip();
        if (name.isEmpty()) {
            return new Result(Outcome.UNKNOWN, null);
        }
        if (registry.takedown(name)) {
            return new Result(Outcome.SKIPPED_TAKEDOWN, null);
        }
        String key = name.toLowerCase(Locale.ROOT);
        Instant now = clock.instant();
        if (misses.missedSince(key, now.minus(MISS_MEMORY))) {
            return new Result(Outcome.SKIPPED_RECENT_MISS, null);
        }
        List<Hint> hints = new ArrayList<>();
        for (String guess : tokenGuesses == null ? List.<String>of() : tokenGuesses) {
            Hint.parse(guess).ifPresent(hints::add);
        }
        if (hints.isEmpty()) {
            slug(name).ifPresent(s -> hints.add(new Hint(null, s, null)));
        }
        boolean unknown = false;
        boolean known = false;
        boolean asked = false;
        for (String provider : ORDER) {
            Optional<Hint> hint = hints.stream().filter(h -> h.provider() == null
                    ? !provider.equals("workday") : h.provider().equals(provider)).findFirst();
            if (hint.isEmpty()) {
                continue;
            }
            Board candidate = new Board(provider, hint.get().token(), name, hint.get().workday());
            Optional<Board> existing = registry.find(provider, candidate.token());
            if (existing.isPresent()) {
                known = true;
                continue;
            }
            asked = true;
            Answer answer = ask(candidate);
            if (answer == Answer.HIT) {
                return registry.addProbed(candidate) ? new Result(Outcome.HIT, candidate)
                        : new Result(Outcome.KNOWN, null);
            }
            unknown |= answer == Answer.UNKNOWN;
        }
        if (unknown) {
            return new Result(Outcome.UNKNOWN, null);
        }
        if (known && !asked) {
            return new Result(Outcome.KNOWN, null);
        }
        misses.recordMiss(key, now);
        return new Result(Outcome.MISS, null);
    }

    private static Optional<String> slug(String company) {
        String s = company.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return Board.SAFE_ID.matcher(s).matches() ? Optional.of(s) : Optional.empty();
    }

    private enum Answer { HIT, MISS, UNKNOWN }

    private Answer ask(Board board) {
        try {
            PoliteHttpClient.Reply reply;
            switch (board.provider()) {
                case "greenhouse" -> reply = http.get("https://" + GREENHOUSE_HOST + "/v1/boards/" + board.token(),
                        PoliteHttpClient.ResponseKind.DETAIL);
                case "ashby" -> reply = http.get("https://" + ASHBY_HOST + "/posting-api/job-board/" + board.token(),
                        PoliteHttpClient.ResponseKind.DETAIL);
                case "lever" -> reply = http.get("https://" + LEVER_HOST + "/v0/postings/" + board.token()
                        + "?mode=json&limit=1", PoliteHttpClient.ResponseKind.DETAIL);
                default -> {
                    Board.Workday w = board.workday();
                    reply = http.post("https://" + w.host().toLowerCase(Locale.ROOT) + WORKDAY_SUFFIX + "/wday/cxs/"
                            + w.tenant() + "/" + w.site() + "/jobs",
                            "{\"appliedFacets\":{},\"limit\":1,\"offset\":0,\"searchText\":\"\"}",
                            PoliteHttpClient.ResponseKind.DETAIL);
                }
            }
            return looksLikeBoard(board.provider(), reply.body()) ? Answer.HIT : Answer.MISS;
        } catch (SourceUnavailableException e) {
            int status = e.status();
            return status == 404 || status == 400 || status == 410 ? Answer.MISS : Answer.UNKNOWN;
        } catch (RuntimeException e) {
            return Answer.UNKNOWN;
        }
    }

    private static boolean looksLikeBoard(String provider, String body) {
        try {
            JsonNode root = JSON.readTree(body);
            if (root == null) {
                return false;
            }
            return switch (provider) {
                case "greenhouse" -> root.isObject() && root.path("name").isTextual();
                case "ashby" -> root.isObject() && root.path("jobs").isArray();
                case "lever" -> root.isArray();
                default -> root.isObject() && (root.path("jobPostings").isArray() || root.path("total").isNumber());
            };
        } catch (java.io.IOException | RuntimeException e) {
            return false;
        }
    }
}
