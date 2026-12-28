package design.seekfolio.jobs;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Predicate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.shared.JacksonConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * PostgreSQL implementation of {@link JobRepository}. Every value is a bound
 * parameter, and nothing here logs posting content.
 */
@Repository
public class JdbcJobRepository implements JobRepository, ListingSource {

    /**
     * {@code content_hash} gates the write of the content columns: when it matches
     * the stored one they keep their stored value. {@code last_seen_at} advances
     * and {@code closed_at} clears regardless, because a sighting means the posting
     * is open. {@code first_seen_at} and the identity columns are never rewritten.
     * A row is always inserted open, whatever {@code closed_at} the caller carried.
     */
    private static final String UPSERT = """
            INSERT INTO job (id, source, source_job_id, company, title, location, workplace,
                             foreign_only, country, countries, places, posted_at, posted_precision, url, description_text,
                             salary_min, salary_max, salary_currency, salary_period, source_updated_at,
                             content_hash, first_seen_at, last_seen_at, closed_at)
            VALUES (:id, :source, :sourceJobId, :company, :title, :location, :workplace,
                    :foreignOnly, :country, :countries, CAST(:places AS jsonb), :postedAt, :postedPrecision, :url, :descriptionText,
                    :salaryMin, :salaryMax, :salaryCurrency, :salaryPeriod, :sourceUpdatedAt,
                    :contentHash, :firstSeenAt, :lastSeenAt, NULL)
            ON CONFLICT (source, source_job_id) DO UPDATE SET
                company           = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.company           ELSE EXCLUDED.company           END,
                title             = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.title             ELSE EXCLUDED.title             END,
                location          = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.location          ELSE EXCLUDED.location          END,
                workplace         = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.workplace         ELSE EXCLUDED.workplace         END,
                foreign_only      = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.foreign_only      ELSE EXCLUDED.foreign_only      END,
                country           = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.country           ELSE EXCLUDED.country           END,
                countries         = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.countries         ELSE EXCLUDED.countries         END,
                places            = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.places            ELSE EXCLUDED.places            END,
                posted_at         = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.posted_at         ELSE EXCLUDED.posted_at         END,
                posted_precision  = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.posted_precision  ELSE EXCLUDED.posted_precision  END,
                url               = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.url               ELSE EXCLUDED.url               END,
                description_text  = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.description_text  ELSE EXCLUDED.description_text  END,
                salary_min        = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.salary_min        ELSE EXCLUDED.salary_min        END,
                salary_max        = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.salary_max        ELSE EXCLUDED.salary_max        END,
                salary_currency   = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.salary_currency   ELSE EXCLUDED.salary_currency   END,
                salary_period     = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.salary_period     ELSE EXCLUDED.salary_period     END,
                source_updated_at = CASE WHEN job.content_hash = EXCLUDED.content_hash THEN job.source_updated_at ELSE EXCLUDED.source_updated_at END,
                content_hash      = EXCLUDED.content_hash,
                last_seen_at      = GREATEST(job.last_seen_at, EXCLUDED.last_seen_at),
                closed_at         = NULL
            """;

    private static final String FIND_ALL_OPEN = """
            SELECT id, source, source_job_id, company, title, location, workplace, foreign_only, country, countries, places,
                   posted_at, posted_precision, url, description_text,
                   salary_min, salary_max, salary_currency, salary_period, source_updated_at,
                   content_hash, first_seen_at, last_seen_at, closed_at
            FROM job
            WHERE closed_at IS NULL
            ORDER BY posted_at DESC, id
            """;

    // The list's read: no description leaves the database for a posting whose saved note still matches its text.
    private static final String FIND_ALL_LISTINGS = """
            SELECT j.id, source, source_job_id, company, title, location, workplace, foreign_only, country, countries,
                   places, posted_at, posted_precision, url, '' AS description_text,
                   salary_min, salary_max, salary_currency, salary_period, source_updated_at,
                   content_hash, first_seen_at, last_seen_at, closed_at,
                   n.job_id AS noted, n.years_required, n.skills, n.sponsorship
            FROM job j
            LEFT JOIN job_signal n ON n.job_id = j.id AND n.rules = :rules AND n.text_md5 = md5(j.description_text)
            WHERE closed_at IS NULL
            ORDER BY posted_at DESC, j.id
            """;
    // The emergency-crawl check's read: titles and places only, and only postings whose title can match.
    private static final String FIND_OPEN_TITLED = """
            SELECT id, source, source_job_id, company, title, location, workplace, foreign_only, country, countries,
                   places, posted_at, posted_precision, url, '' AS description_text,
                   salary_min, salary_max, salary_currency, salary_period, source_updated_at,
                   content_hash, first_seen_at, last_seen_at, closed_at
            FROM job
            WHERE closed_at IS NULL
              AND EXISTS (SELECT 1 FROM unnest(CAST(:words AS text[])) AS w(word) WHERE strpos(lower(title), w.word) > 0)
            ORDER BY posted_at DESC, id
            """;
    private static final String FIND_TEXTS = """
            SELECT id, description_text, md5(description_text) AS text_md5 FROM job WHERE id IN (:ids)
            """;
    private static final String SAVE_NOTE = """
            INSERT INTO job_signal (job_id, rules, text_md5, years_required, skills, sponsorship)
            VALUES (:id, :rules, :md5, :years, :skills, :sponsorship)
            ON CONFLICT (job_id) DO UPDATE SET rules = EXCLUDED.rules, text_md5 = EXCLUDED.text_md5,
                years_required = EXCLUDED.years_required, skills = EXCLUDED.skills, sponsorship = EXCLUDED.sponsorship
            """;
    private static final int NOTE_CHUNK = 500;
    private static final String FIND_OPEN_FIRST_SEEN_AFTER = """
            SELECT id, source, source_job_id, company, title, location, workplace, foreign_only, country, countries, places,
                   posted_at, posted_precision, url, description_text,
                   salary_min, salary_max, salary_currency, salary_period, source_updated_at,
                   content_hash, first_seen_at, last_seen_at, closed_at
            FROM job
            WHERE closed_at IS NULL AND first_seen_at > :since
            ORDER BY first_seen_at DESC, id
            """;

    private static final String FIND_OPEN_TEXT = """
            SELECT description_text FROM job WHERE id = :id AND closed_at IS NULL
            """;

    private static final String CLOSE_NOT_SEEN = """
            UPDATE job SET closed_at = :now
            WHERE source = :source AND closed_at IS NULL AND last_seen_at < :cutoff
            """;

    private static final String MARK_SEEN = """
            UPDATE job SET last_seen_at = GREATEST(last_seen_at, :seenAt), closed_at = NULL
            WHERE source = :source AND source_job_id IN (:ids)
            """;

    /** The job_raw row of each deleted posting goes with it (ON DELETE CASCADE). */
    private static final String DELETE_CLOSED = """
            DELETE FROM job
            WHERE id IN (SELECT id FROM job WHERE closed_at < :cutoff ORDER BY closed_at, id LIMIT :batch)
            """;

    private static final String FIND_STAMPS = """
            SELECT source_job_id, source_updated_at FROM job WHERE source = :source
            """;

    /** Ids per statement: well inside the driver's bind-parameter limit. */
    private static final Logger LOG = LoggerFactory.getLogger(JdbcJobRepository.class);
    private static final int MARK_SEEN_CHUNK = 1000;

    private static final ObjectMapper JSON = JacksonConfig.hardenedMapper();

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public JdbcJobRepository(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void upsertAll(List<Job> jobs) {
        if (jobs.isEmpty()) {
            return;
        }
        // One batch must not conflict with itself: PostgreSQL rejects a row that
        // would update the same target row twice in one statement. Last one wins.
        Map<String, Job> byNaturalKey = new LinkedHashMap<>();
        for (Job job : jobs) {
            byNaturalKey.put(job.source() + '\u001f' + job.sourceJobId(), job);
        }
        SqlParameterSource[] batch = byNaturalKey.values().stream()
                .map(JdbcJobRepository::toParameters)
                .toArray(SqlParameterSource[]::new);
        try {
            jdbc.batchUpdate(UPSERT, batch);
        } catch (DataAccessException e) {
            // Not chained: the driver's message carries the failing row's content.
            throw new JobPersistenceException("upsert failed: sources=" + new TreeSet<>(
                    jobs.stream().map(Job::source).toList())
                    + " batchSize=" + jobs.size() + sqlStateOf(e));
        }
    }

    @Override
    @Transactional
    public void markSeen(String source, Collection<String> sourceJobIds, Instant seenAt) {
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(sourceJobIds));
        try {
            for (int from = 0; from < ids.size(); from += MARK_SEEN_CHUNK) {
                jdbc.update(MARK_SEEN, new MapSqlParameterSource()
                        .addValue("source", source)
                        .addValue("seenAt", utc(seenAt))
                        .addValue("ids", ids.subList(from, Math.min(ids.size(), from + MARK_SEEN_CHUNK))));
            }
        } catch (DataAccessException e) {
            throw new JobPersistenceException("mark seen failed: source=" + source + " batchSize=" + ids.size()
                    + sqlStateOf(e));
        }
    }

    @Override
    public Map<String, Instant> findSourceUpdatedAt(String source) {
        Map<String, Instant> stamps = new HashMap<>();
        try {
            jdbc.query(FIND_STAMPS, new MapSqlParameterSource("source", source),
                    rs -> {
                        stamps.put(rs.getString("source_job_id"), instant(rs, "source_updated_at"));
                    });
        } catch (DataAccessException e) {
            throw new JobPersistenceException("lookup failed: source=" + source + sqlStateOf(e));
        }
        return stamps;
    }

    @Override
    public List<Job> findAllOpen() {
        return jdbc.query(FIND_ALL_OPEN, JdbcJobRepository::toJob);
    }

    @Override
    public void visitOpenTitled(List<String> titleWords, Predicate<Job> visitor) {
        if (titleWords.isEmpty()) {
            return;
        }
        try {
            jdbc.query(FIND_OPEN_TITLED, new MapSqlParameterSource("words", titleWords.toArray(String[]::new)),
                    (ResultSet rs) -> {
                        int row = 0;
                        while (rs.next() && visitor.test(toJob(rs, row++))) {
                            // the visitor has what it needs once it says so
                        }
                        return null;
                    });
        } catch (DataAccessException e) {
            throw new JobPersistenceException("titled read failed: words=" + titleWords.size() + sqlStateOf(e));
        }
    }

    @Override
    public List<Listing> findAllOpenListings() {
        List<Job> open = new ArrayList<>();
        Map<String, JobSignals> notes = new HashMap<>();
        jdbc.query(FIND_ALL_LISTINGS, new MapSqlParameterSource("rules", JobSignals.RULES), rs -> {
            Job job = toJob(rs, open.size());
            open.add(job);
            if (rs.getString("noted") != null) {
                String skills = rs.getString("skills");
                notes.put(job.id(), new JobSignals((Integer) rs.getObject("years_required"),
                        skills.isEmpty() ? List.of() : List.of(skills.split("\\|")), rs.getString("sponsorship")));
            }
        });
        List<String> missing = open.stream().map(Job::id).filter(id -> !notes.containsKey(id)).toList();
        for (int from = 0; from < missing.size(); from += NOTE_CHUNK) {
            writeNotes(missing.subList(from, Math.min(from + NOTE_CHUNK, missing.size())), notes);
        }
        return open.stream().map(job -> new Listing(job, notes.getOrDefault(job.id(), JobSignals.of(null)))).toList();
    }

    /** Reads the text of postings that have no current note, and saves one for each. A failed save is retried later. */
    private void writeNotes(List<String> ids, Map<String, JobSignals> notes) {
        List<MapSqlParameterSource> rows = new ArrayList<>();
        jdbc.query(FIND_TEXTS, new MapSqlParameterSource("ids", ids), rs -> {
            JobSignals signals = JobSignals.of(rs.getString("description_text"));
            notes.put(rs.getString("id"), signals);
            rows.add(new MapSqlParameterSource("id", rs.getString("id"))
                    .addValue("rules", JobSignals.RULES)
                    .addValue("md5", rs.getString("text_md5"))
                    .addValue("years", signals.yearsRequired())
                    .addValue("skills", String.join("|", signals.skills()))
                    .addValue("sponsorship", signals.sponsorship()));
        });
        try {
            jdbc.batchUpdate(SAVE_NOTE, rows.toArray(MapSqlParameterSource[]::new));
        } catch (DataAccessException e) {
            LOG.warn("job notes not saved: count={}{}", rows.size(), sqlStateOf(e));
        }
    }

    @Override
    public List<Job> openJobsFirstSeenAfter(Instant since) {
        try {
            return jdbc.query(FIND_OPEN_FIRST_SEEN_AFTER, new MapSqlParameterSource("since", utc(since)),
                    JdbcJobRepository::toJob);
        } catch (DataAccessException e) {
            throw new JobPersistenceException("new postings read failed" + sqlStateOf(e));
        }
    }

    @Override
    public Optional<String> findOpenText(String id) {
        try {
            return jdbc.query(FIND_OPEN_TEXT, new MapSqlParameterSource("id", id), (rs, row) -> Objects.requireNonNullElse(rs.getString(1), ""))
                    .stream().findFirst();
        } catch (DataAccessException e) {
            throw new JobPersistenceException("text read failed" + sqlStateOf(e));
        }
    }

    @Override
    public int countOpen(String source) {
        try {
            return jdbc.queryForObject("SELECT count(*) FROM job WHERE source = :source AND closed_at IS NULL",
                    new MapSqlParameterSource("source", source), Integer.class);
        } catch (DataAccessException e) {
            throw new JobPersistenceException("count failed: source=" + source + sqlStateOf(e));
        }
    }

    @Override
    @Transactional
    public void closeNotSeenSince(String source, Instant cutoff) {
        try {
            jdbc.update(CLOSE_NOT_SEEN, new MapSqlParameterSource()
                    .addValue("source", source)
                    .addValue("cutoff", utc(cutoff))
                    .addValue("now", utc(clock.instant())));
        } catch (DataAccessException e) {
            throw new JobPersistenceException("close failed: source=" + source + sqlStateOf(e));
        }
    }

    @Override
    public int deleteClosedBefore(Instant cutoff, int batchSize) {
        int total = 0;
        try {
            int deleted;
            do {
                // One statement, one transaction per batch: a long purge never holds a long lock.
                deleted = jdbc.update(DELETE_CLOSED, new MapSqlParameterSource()
                        .addValue("cutoff", utc(cutoff))
                        .addValue("batch", batchSize));
                total += deleted;
            } while (deleted >= batchSize);
        } catch (DataAccessException e) {
            throw new JobPersistenceException("retention delete failed after " + total + " deleted"
                    + sqlStateOf(e));
        }
        return total;
    }

    /** {@code " sqlState=XXXXX"} if any cause carries one, else empty. */
    private static String sqlStateOf(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return " sqlState=" + sql.getSQLState();
            }
        }
        return "";
    }

    private static SqlParameterSource toParameters(Job job) {
        Salary salary = job.salary();
        return new MapSqlParameterSource()
                .addValue("id", job.id())
                .addValue("source", job.source())
                .addValue("sourceJobId", job.sourceJobId())
                .addValue("company", job.company())
                .addValue("title", job.title())
                .addValue("location", job.location())
                .addValue("workplace", job.workplace())
                .addValue("foreignOnly", job.foreignOnly())
                .addValue("country", job.country(), java.sql.Types.CHAR)
                .addValue("countries", job.countries().toArray(String[]::new))
                .addValue("places", placesJson(job.places()))
                .addValue("postedAt", utc(job.postedAt()))
                .addValue("postedPrecision", job.postedPrecision().name())
                .addValue("url", job.url())
                .addValue("descriptionText", job.descriptionText())
                .addValue("salaryMin", salary == null ? null : salary.min(), java.sql.Types.NUMERIC)
                .addValue("salaryMax", salary == null ? null : salary.max(), java.sql.Types.NUMERIC)
                .addValue("salaryCurrency", salary == null ? null : salary.currency(), java.sql.Types.VARCHAR)
                .addValue("salaryPeriod", salary == null ? null : salary.period().name(), java.sql.Types.VARCHAR)
                .addValue("sourceUpdatedAt", utc(job.sourceUpdatedAt()), java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("contentHash", job.contentHash())
                .addValue("firstSeenAt", utc(job.firstSeenAt()))
                .addValue("lastSeenAt", utc(job.lastSeenAt()));
    }

    private static Job toJob(ResultSet rs, int rowNum) throws SQLException {
        BigDecimal salaryMin = rs.getBigDecimal("salary_min");
        Salary salary = salaryMin == null
                ? null
                : new Salary(salaryMin, rs.getBigDecimal("salary_max"), rs.getString("salary_currency"),
                        PayPeriod.valueOf(rs.getString("salary_period")));
        return new Job(
                rs.getString("id"),
                rs.getString("source"),
                rs.getString("source_job_id"),
                rs.getString("company"),
                rs.getString("title"),
                rs.getString("location"),
                rs.getString("workplace"),
                rs.getBoolean("foreign_only"),
                rs.getString("country"),
                countries(rs),
                places(rs),
                instant(rs, "posted_at"),
                PostedPrecision.valueOf(rs.getString("posted_precision")),
                rs.getString("url"),
                rs.getString("description_text"),
                salary,
                instant(rs, "source_updated_at"),
                rs.getString("content_hash"),
                instant(rs, "first_seen_at"),
                instant(rs, "last_seen_at"),
                instant(rs, "closed_at"));
    }

    private static List<String> countries(ResultSet rs) throws SQLException {
        java.sql.Array array = rs.getArray("countries");
        return array == null ? List.of() : List.of((String[]) array.getArray());
    }

    private static String placesJson(List<Place> places) {
        try {
            return JSON.writeValueAsString(places);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("places could not be serialised", e);
        }
    }

    private static List<Place> places(ResultSet rs) throws SQLException {
        String json = rs.getString("places");
        try {
            return json == null ? List.of() : List.of(JSON.readValue(json, Place[].class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored places could not be read", e);
        }
    }

    /** pgjdbc binds {@link OffsetDateTime} to {@code timestamptz}; it does not accept {@link Instant}. */
    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
