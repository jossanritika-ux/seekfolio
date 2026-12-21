package design.seekfolio.jobs;

import java.sql.SQLException;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.shared.JacksonConfig;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** PostgreSQL implementation of {@link JobPlacesStore}. Nothing here logs or reports posting content. */
@Repository
public class JdbcJobPlacesStore implements JobPlacesStore {

    private static final String FIND = """
            SELECT j.id, j.source, j.source_job_id, j.company, r.payload::text AS payload, j.countries, j.places::text AS places
            FROM job j JOIN job_raw r ON r.job_id = j.id
            WHERE j.id > :after
            ORDER BY j.id
            LIMIT :limit
            """;

    private static final String UPDATE = """
            UPDATE job SET countries = :countries, places = CAST(:places AS jsonb) WHERE id = :id
            """;

    private static final ObjectMapper JSON = JacksonConfig.hardenedMapper();

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcJobPlacesStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Stored> findWithPayloadAfter(String afterId, int limit) {
        try {
            return jdbc.query(FIND, new MapSqlParameterSource().addValue("after", afterId).addValue("limit", limit),
                    (rs, row) -> {
                        java.sql.Array countries = rs.getArray("countries");
                        return new Stored(rs.getString("id"), rs.getString("source"), rs.getString("source_job_id"),
                                rs.getString("company"), rs.getString("payload"),
                                countries == null ? List.of() : List.of((String[]) countries.getArray()),
                                places(rs.getString("places")));
                    });
        } catch (DataAccessException e) {
            throw new JobPersistenceException("places read failed" + sqlStateOf(e));
        }
    }

    @Override
    public void updateCountriesAndPlaces(String id, List<String> countries, List<Place> places) {
        try {
            jdbc.update(UPDATE, new MapSqlParameterSource()
                    .addValue("id", id)
                    .addValue("countries", countries.toArray(String[]::new))
                    .addValue("places", JSON.writeValueAsString(places)));
        } catch (JsonProcessingException e) {
            throw new JobPersistenceException("places could not be serialised");
        } catch (DataAccessException e) {
            throw new JobPersistenceException("places update failed" + sqlStateOf(e));
        }
    }

    private static List<Place> places(String json) {
        try {
            return json == null ? List.of() : List.of(JSON.readValue(json, Place[].class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored places could not be read");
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
