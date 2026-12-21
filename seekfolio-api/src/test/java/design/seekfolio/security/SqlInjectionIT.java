package design.seekfolio.security;

import java.time.Instant;
import java.util.List;

import design.seekfolio.ingest.Normalizer;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Hostile text, through the real path (normalizer, repository, real PostgreSQL migrated by the real
 * Flyway scripts) and back out. If any statement concatenated a value, the first of these would
 * drop the table; if one mangled a value, the read-back would differ.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SqlInjectionIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String INJECTION = "Designer'); DROP TABLE job;--";

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @Autowired
    private JobRepository repository;

    @Autowired
    private Normalizer normalizer;

    @Autowired
    private design.seekfolio.jobs.JobApiController controller;

    private static void awaitConnectable() {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        while (true) {
            try (java.sql.Connection ignored = java.sql.DriverManager.getConnection(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
                return;
            } catch (java.sql.SQLException e) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("postgres never became connectable", e);
                }
                try {
                    Thread.sleep(250);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ie);
                }
            }
        }
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        awaitConnectable();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void clean() {
        jdbc.getJdbcTemplate().update("DELETE FROM job");
    }

    private static RawPosting raw(String id, String title, String company, String location, String description) {
        return new RawPosting(id, "greenhouse:acme", id, company, title, location, "", "2026-12-09T12:00:00+00:00",
                "https://boards.greenhouse.io/acme/jobs/1", description, null, null, null, null, null);
    }

    private Job storeAndRead(RawPosting posting) {
        Job normalized = normalizer.normalize(posting).orElseThrow();
        repository.upsertAll(List.of(normalized));
        List<Job> open = repository.findAllOpen();
        assertThat(open).hasSize(1);
        assertThat(open.get(0)).as("the stored row is the normalized posting, field for field").isEqualTo(normalized);
        return open.get(0);
    }

    private void assertTheTableIsStillThere() {
        assertThat(jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_name = 'job'", Integer.class)).isOne();
    }

    @Test
    void jobFieldsContainingSqlMetacharactersRoundTripIntact() {
        Job job = storeAndRead(raw("1", INJECTION, "Acme'; DELETE FROM job;--", "Remote' OR '1'='1",
                "'); UPDATE job SET title = 'pwned'; --\nsecond line"));

        assertThat(job.title()).isEqualTo(INJECTION);
        assertThat(job.company()).isEqualTo("Acme'; DELETE FROM job;--");
        assertThat(job.location()).isEqualTo("Remote' OR '1'='1");
        assertThat(job.descriptionText()).isEqualTo("'); UPDATE job SET title = 'pwned'; --\nsecond line");
        assertTheTableIsStillThere();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "O'Brien \"quoted\" Designer",
            "back\\slash \\' \\\\ end",
            "semi;colon -- comment /* block */ end",
            "percent % underscore _ like",
            "colon :name and ?question marks",
            "$$ dollar $1 quoting $tag$ x $tag$",
            "unicode ünï 設計 🎨 ‮ rtl",
            "tab\tand\nnewline\r\nand emoji 👩‍🎨",
    })
    void otherMetacharactersAreStoredVerbatim(String title) {
        Job job = storeAndRead(raw("1", title, "Co", "Remote", "description"));

        assertThat(job.title()).isEqualTo(title);
        assertTheTableIsStillThere();
    }

    @Test
    void aNulByteIsStrippedByTheNormalizerNotTheDatabaseError() {
        Job job = storeAndRead(raw("1", "Designer\u0000'); DROP TABLE job;--", "Co", "Remote", "desc\u0000ription"));

        assertThat(job.title()).isEqualTo("Designer'); DROP TABLE job;--");
        assertThat(job.descriptionText()).isEqualTo("description");
    }

    @Test
    void aVeryLongHostileValueIsStoredWhole() {
        String title = ("Designer'); DROP TABLE job;-- ").repeat(20_000);

        assertThat(storeAndRead(raw("1", title, "Co", "Remote", "d")).title()).isEqualTo(title);
        assertTheTableIsStillThere();
    }

    @Test
    void theTextLookupBindsAHostileIdAndOnlyEverReadsOpenRows() {
        Job posted = normalizer.normalize(raw("1", "Product Designer", "Co", "Remote", "the 'real' text; --")).orElseThrow();
        repository.upsertAll(List.of(posted));

        assertThat(repository.findOpenText(posted.id())).contains("the 'real' text; --");
        for (String hostile : List.of(posted.id() + "' OR '1'='1", "x'; DROP TABLE job;--", "%", "_", "")) {
            assertThat(repository.findOpenText(hostile)).as(hostile).isEmpty();
        }
        assertTheTableIsStillThere();

        repository.closeNotSeenSince(posted.source(), Instant.now().plusSeconds(3600));
        assertThat(repository.findOpenText(posted.id())).as("a closed posting has no text to serve").isEmpty();
    }

    @Test
    void theTextEndpointRefusesAHostileIdBeforeTheStore() {
        Job posted = normalizer.normalize(raw("1", "Product Designer", "Co", "Remote", "text")).orElseThrow();
        repository.upsertAll(List.of(posted));

        for (String hostile : List.of(posted.id() + "' OR '1'='1", "x'; DROP TABLE job;--", "a b", "../x")) {
            var response = controller.text(hostile, new org.springframework.mock.web.MockHttpServletRequest(), null);
            assertThat(response.getStatusCode().value()).as(hostile).isEqualTo(400);
            assertThat(new String(response.getBody(), java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("{\"error\":\"bad_id\"}");
        }
        var found = controller.text(posted.id(), new org.springframework.mock.web.MockHttpServletRequest(), null);
        assertThat(found.getStatusCode().value()).isEqualTo(200);
        assertTheTableIsStillThere();
    }

    @Test
    void hostileIdsAndSourcesInTheOtherStatementsAreBoundToo() {
        Job kept = normalizer.normalize(raw("2", "Product Designer", "Co", "Remote", "d")).orElseThrow();
        Job hostile = normalizer.normalize(new RawPosting("1'; DROP TABLE job;--", "greenhouse:acme' OR '1'='1",
                "1'; DROP TABLE job;--", "Co", INJECTION, "Remote", "", "2026-12-09T12:00:00+00:00", null, "d",
                null, null, null, null, null)).orElseThrow();
        repository.upsertAll(List.of(kept, hostile));

        Instant later = Instant.now().plusSeconds(60);
        repository.markSeen(hostile.source(), List.of(hostile.sourceJobId(), "x' OR '1'='1"), later);
        assertThat(repository.findSourceUpdatedAt(hostile.source())).containsOnlyKeys(hostile.sourceJobId());
        assertThat(repository.countOpen(hostile.source())).isOne();
        repository.closeNotSeenSince(hostile.source(), later.plusSeconds(3600));
        assertThat(repository.countOpen(hostile.source())).isZero();

        assertThat(repository.findAllOpen()).as("the other board's posting is untouched").containsExactly(kept);
        assertTheTableIsStillThere();
    }
}
