package design.seekfolio.jobs;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * PostgreSQL implementation of {@link PostingKeywordStore}. Every term is a bound parameter, matched with
 * {@code strpos}, which has no wildcards at all; nothing here logs posting text or terms.
 *
 * <p>The document frequencies of all of a request's terms come from one sequential scan of the open
 * postings: each row's text is lower-cased once, with {@code -} and {@code /} turned into spaces, and
 * every term of the bound {@code text[]} is looked for in it with {@code strpos}. Measured on 8,300
 * synthetic postings of 5.4 KB in a local PostgreSQL 16 container: about 2.7 s for 60 terms, against
 * 9 s with one {@code LIKE '%term%'} per term and 106 s when the lower-casing was not kept apart and
 * PostgreSQL repeated it for every term. A term is a substring
 * match, so "sql" also counts "mysql": a short term's frequency errs high, which only ranks it lower.
 *
 * <p>That scan is capped: {@link ScanLimiter} allows only a few at once across this class and
 * {@link JdbcCustomSkillIndex} together and cancels one that runs past its statement timeout, raising
 * {@link ScanUnavailableException} either way. {@link KeywordService} answers that with "not available
 * yet" rather than a 500.
 */
@Repository
public class JdbcPostingKeywordStore implements PostingKeywordStore {

    private static final String FIND_OPEN = """
            SELECT company, location, description_text FROM job WHERE id = :id AND closed_at IS NULL
            """;

    private static final String COUNT_OPEN = """
            SELECT count(*) FROM job WHERE closed_at IS NULL
            """;

    /**
     * One row per term that at least one open posting contains. {@code OFFSET 0} keeps the lower-cased
     * text from being inlined into the lateral join, where it would be worked out again for every term.
     */
    private static final String DOCUMENT_FREQUENCIES = """
            SELECT m.term, count(*) AS df
            FROM (SELECT replace(replace(lower(description_text), '-', ' '), '/', ' ') AS t
                  FROM job WHERE closed_at IS NULL OFFSET 0) open_text
            CROSS JOIN LATERAL (SELECT u.term FROM unnest(CAST(:terms AS text[])) AS u(term)
                                WHERE strpos(open_text.t, u.term) > 0) m
            GROUP BY m.term
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ScanLimiter limiter;

    public JdbcPostingKeywordStore(NamedParameterJdbcTemplate jdbc, ScanLimiter limiter) {
        this.jdbc = jdbc;
        this.limiter = limiter;
    }

    @Override
    public Optional<Posting> findOpen(String id) {
        try {
            return jdbc.query(FIND_OPEN, new MapSqlParameterSource("id", id), (rs, row) -> new Posting(
                    rs.getString("company"), rs.getString("location"), rs.getString("description_text")))
                    .stream().findFirst();
        } catch (DataAccessException e) {
            throw new JobPersistenceException("keyword posting read failed" + sqlStateOf(e));
        }
    }

    @Override
    public Frequencies documentFrequencies(List<String> terms) {
        List<String> distinct = List.copyOf(new LinkedHashSet<>(terms));
        Map<String, Integer> df = new HashMap<>();
        distinct.forEach(term -> df.put(term, 0));
        try {
            // Both statements walk every open posting, so the pair takes one permit and runs under one
            // statement timeout (ScanLimiter). The lambda's parameter deliberately shadows the field: the
            // template handed in is the one bound to the connection the timeout is set on, and the name
            // keeps these statements where security/SqlConstructionTest can still see them.
            return limiter.scan(ScanLimiter.KEYWORDS, jdbc -> {
                int open = jdbc.queryForObject(COUNT_OPEN, new MapSqlParameterSource(), Integer.class);
                if (!distinct.isEmpty()) {
                    jdbc.query(DOCUMENT_FREQUENCIES, new MapSqlParameterSource("terms", distinct.toArray(String[]::new)),
                            rs -> {
                                df.put(rs.getString("term"), rs.getInt("df"));
                            });
                }
                return new Frequencies(open, df);
            });
        } catch (DataAccessException e) {
            throw new JobPersistenceException("keyword frequency scan failed: terms=" + distinct.size() + sqlStateOf(e));
        }
    }

    private static String sqlStateOf(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return " sqlState=" + sql.getSQLState();
            }
        }
        return "";
    }
}
