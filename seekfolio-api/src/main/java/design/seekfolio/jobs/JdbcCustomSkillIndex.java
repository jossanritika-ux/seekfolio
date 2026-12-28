package design.seekfolio.jobs;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Which open postings name a custom must-have skill ({@link CustomSkills}). The in-memory list carries no posting
 * text and ~8,300 descriptions would not fit the instance's memory, so each skill is one query: an {@code ILIKE}
 * prefilter on the skill's longest word, then the whole-word rule as a PostgreSQL {@code ~*}. Only the ids come back.
 * The answer is kept per skill for {@link #TTL}, in at most {@link #MAX_ENTRIES} entries (the oldest go first).
 *
 * <p>A kept answer is handed back before any permit is asked for, so a repeat costs nothing. A query that
 * does have to run goes through {@link ScanLimiter}, which allows only a few at once across this class and
 * {@link JdbcPostingKeywordStore} together and cancels one that runs too long; either way the skill is
 * "not stated" for this request, which is what a failed lookup has always meant here.
 *
 * <p>{@link JobSearch#run(java.util.List, JobSearch.Query, Instant)} is called statically by the controller, so this
 * bean hands itself to {@link JobSearch} when it starts.
 */
@Repository
public class JdbcCustomSkillIndex implements CustomSkills.Index {

    static final Duration TTL = Duration.ofMinutes(10);
    static final int MAX_ENTRIES = 32;

    private static final Logger LOG = LoggerFactory.getLogger(JdbcCustomSkillIndex.class);

    private static final String MATCHING = """
            SELECT id FROM job
            WHERE closed_at IS NULL
              AND (title || ' ' || description_text) ILIKE :like ESCAPE '\\'
              AND (title || ' ' || description_text) ~* :regex
            """;

    private record Kept(Instant at, Set<String> ids) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final ScanLimiter limiter;
    private final Clock clock;
    private final Map<String, Kept> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Kept> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    public JdbcCustomSkillIndex(NamedParameterJdbcTemplate jdbc, ScanLimiter limiter, Clock clock) {
        this.jdbc = jdbc;
        this.limiter = limiter;
        this.clock = clock;
    }

    @PostConstruct
    void register() {
        JobSearch.use(this);
    }

    @Override
    public Set<String> idsMentioning(String skill) {
        String key = skill.strip().toLowerCase(Locale.ROOT);
        Instant now = clock.instant();
        synchronized (cache) {
            Kept kept = cache.get(key);
            if (kept != null && kept.at().plus(TTL).isAfter(now)) {
                return kept.ids();
            }
        }
        Set<String> ids;
        try {
            // The lambda's parameter deliberately shadows the field: the template handed in is the one
            // bound to the connection whose statement timeout is set, and keeping the name means
            // security/SqlConstructionTest still sees this statement.
            ids = limiter.scan(ScanLimiter.CUSTOM_SKILLS, jdbc -> Set.copyOf(
                    jdbc.queryForList(MATCHING, new MapSqlParameterSource()
                            .addValue("like", CustomSkills.likePattern(key))
                            .addValue("regex", CustomSkills.postgresRegex(key)), String.class)));
        } catch (ScanUnavailableException e) {
            // Too many scans in flight, or PostgreSQL cancelled this one: "not stated", not a 500. Not
            // cached either, so the next request tries again instead of being stuck for the whole TTL.
            LOG.warn("custom skill lookup degraded: {}", e.getClass().getSimpleName());
            return null;
        } catch (DataAccessException e) {
            // Never the message or the skill: a driver error can carry connection details.
            LOG.warn("custom skill lookup failed: {}", e.getClass().getSimpleName());
            return null;
        }
        synchronized (cache) {
            cache.put(key, new Kept(now, ids));
        }
        return ids;
    }
}
