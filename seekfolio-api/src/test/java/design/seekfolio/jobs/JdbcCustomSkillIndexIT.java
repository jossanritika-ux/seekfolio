package design.seekfolio.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Custom must-have skills against a real PostgreSQL: the whole-word rule and the escaping are the database's. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class JdbcCustomSkillIndexIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @Autowired
    private JobRepository repository;

    @Autowired
    private JdbcCustomSkillIndex index;

    @BeforeEach
    void seed() {
        jdbc.getJdbcTemplate().update("DELETE FROM job");
        repository.upsertAll(List.of(
                job("react", "Frontend Engineer", "We build with React and Redux."),
                job("r", "Data Scientist", "Statistics in R, plus SQL."),
                job("cpp", "Systems Engineer", "Modern C++ and some C."),
                job("c", "Firmware Engineer", "Embedded C only."),
                job("node", "Backend Engineer", "Node.js services on AWS."),
                job("nodex", "Backend Engineer", "Our nodexjs tool."),
                job("pct", "Designer", "Design 100% of the time."),
                job("under", "Designer", "Uses a_b naming."),
                job("titled", "Kotlin Developer", "Android apps."),
                job("closed", "Kotlin Developer", "Kotlin.")));
        jdbc.getJdbcTemplate().update("UPDATE job SET closed_at = now() WHERE source_job_id = 'closed'");
    }

    private static Job job(String id, String title, String description) {
        return Job.of("gh-acme-" + id, "greenhouse:acme", id, "Acme", title, "Remote", "remote", false, null, T0,
                PostedPrecision.TIMESTAMP, "https://example.com/" + id, description, null, T0, T0, T0, null);
    }

    @Test
    void aSkillMatchesWholeWordsOnlyInTitleOrTextOfOpenPostings() {
        assertThat(index.idsMentioning("R")).containsExactly("gh-acme-r");
        assertThat(index.idsMentioning("react")).containsExactly("gh-acme-react");
        assertThat(index.idsMentioning("C++")).containsExactly("gh-acme-cpp");
        assertThat(index.idsMentioning("C")).containsExactlyInAnyOrder("gh-acme-cpp", "gh-acme-c");
        assertThat(index.idsMentioning("Node.js")).containsExactly("gh-acme-node");
        assertThat(index.idsMentioning("kotlin")).containsExactly("gh-acme-titled");
    }

    @Test
    void percentAndUnderscoreAreNotWildcards() {
        assertThat(index.idsMentioning("100%")).containsExactly("gh-acme-pct");
        assertThat(index.idsMentioning("%")).as("a lone %% is inside 100%%, not a word").isEmpty();
        assertThat(index.idsMentioning("a_b")).containsExactly("gh-acme-under");
        assertThat(index.idsMentioning("a%b")).isEmpty();
        assertThat(index.idsMentioning("_")).isEmpty();
    }

    @Test
    void anAnswerIsKeptForTheTtl() {
        assertThat(index.idsMentioning("Rust")).isEmpty();
        repository.upsertAll(List.of(job("rust", "Engineer", "Rust everywhere.")));
        assertThat(index.idsMentioning("rust")).as("cached, case-insensitively").isEmpty();
    }

    @Test
    void theSearchUsesTheIndexOnceTheApplicationHasStarted() {
        JobResponse.Item react = item("gh-acme-react", "2026-12-02"), r = item("gh-acme-r", "2026-12-01");
        JobSearch.Rules rules = new JobSearch.Rules(null, null, "Remote only", null, List.of("R"), false);
        JobSearch.Query query = new JobSearch.Query(null, null, null, null, null, "fit", null, null, null, null, rules);

        assertThat(JobSearch.run(List.of(react, r), query, T0).jobs()).extracting(JobResponse.Item::id)
                .containsExactly("gh-acme-r", "gh-acme-react");
    }

    private static JobResponse.Item item(String id, String posted) {
        return new JobResponse.Item(id, "Acme", "Engineer", "Remote", "", false, "US", List.of("US"), List.of(), posted,
                "DATE", "", new JobSignals(null, List.of(), null), null, null, null);
    }
}
