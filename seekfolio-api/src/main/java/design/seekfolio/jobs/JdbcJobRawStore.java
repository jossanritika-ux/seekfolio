package design.seekfolio.jobs;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** PostgreSQL implementation of {@link JobRawStore}. Nothing here logs or reports payload content. */
@Repository
public class JdbcJobRawStore implements JobRawStore {

    /** Keyed through (source, source_job_id) so that the row written is the stored posting's own. */
    private static final String UPSERT = """
            INSERT INTO job_raw (job_id, payload, fetched_at)
            SELECT j.id, CAST(:payload AS jsonb), :fetchedAt FROM job j
            WHERE j.source = :source AND j.source_job_id = :sourceJobId
            ON CONFLICT (job_id) DO UPDATE SET payload = EXCLUDED.payload, fetched_at = EXCLUDED.fetched_at
            """;

    private static final String STALE = """
            SELECT j.source_job_id FROM job j LEFT JOIN job_raw r ON r.job_id = j.id
            WHERE j.source = :source AND (r.job_id IS NULL OR r.fetched_at < :before)
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcJobRawStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void upsertAll(List<Entry> entries, Instant fetchedAt) {
        Map<String, Entry> byNaturalKey = new LinkedHashMap<>();
        for (Entry entry : entries) {
            if (storable(entry.payload())) {
                byNaturalKey.put(entry.source() + '\u001f' + entry.sourceJobId(), entry);
            }
        }
        if (byNaturalKey.isEmpty()) {
            return;
        }
        SqlParameterSource[] batch = byNaturalKey.values().stream()
                .map(e -> new MapSqlParameterSource()
                        .addValue("source", e.source())
                        .addValue("sourceJobId", e.sourceJobId())
                        .addValue("payload", e.payload())
                        .addValue("fetchedAt", fetchedAt.atOffset(ZoneOffset.UTC)))
                .toArray(SqlParameterSource[]::new);
        try {
            jdbc.batchUpdate(UPSERT, batch);
        } catch (DataAccessException e) {
            // Not chained: the driver's message can quote the payload.
            throw new JobPersistenceException("raw upsert failed: sources=" + new TreeSet<>(
                    byNaturalKey.values().stream().map(Entry::source).toList()) + " batchSize=" + batch.length);
        }
    }

    @Override
    public Set<String> findStale(String source, Instant fetchedBefore) {
        Set<String> ids = new HashSet<>();
        try {
            jdbc.query(STALE, new MapSqlParameterSource("source", source)
                    .addValue("before", fetchedBefore.atOffset(ZoneOffset.UTC)),
                    rs -> {
                        ids.add(rs.getString("source_job_id"));
                    });
        } catch (DataAccessException e) {
            throw new JobPersistenceException("raw lookup failed: source=" + source);
        }
        return ids;
    }

    private static boolean storable(String payload) {
        return payload != null && !payload.isBlank() && !payload.contains("\\u0000");
    }
}
