package design.seekfolio.accounts;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobRepository;
import design.seekfolio.jobs.PostedPrecision;
import design.seekfolio.jobs.PostingKeywordStore;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /api/jobs/{id}/keywords} over the real security chain and PostgreSQL: keywords for an open
 * posting ranked by the real document-frequency scan, the 404 of the text endpoint for an unknown or
 * closed one, 401 for an anonymous caller, the request budget, and a term's {@code %} and {@code _}
 * meaning themselves.
 */
class JobKeywordsIT extends AccountsIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant T = Instant.parse("2026-12-19T10:00:00Z");

    @Autowired
    private JobRepository jobs;

    @Autowired
    private PostingKeywordStore store;

    @BeforeEach
    void emptyJobs() {
        jdbc.getJdbcTemplate().update("DELETE FROM job");
    }

    private static Job posting(String sourceJobId, String company, String text) {
        return Job.of("gh-kw-" + sourceJobId, "greenhouse:kw", sourceJobId, company, "Product Designer", "Seattle, WA",
                "remote", false, null, T, PostedPrecision.TIMESTAMP, "https://example.com/" + sourceJobId, text, null,
                null, T, T, null);
    }

    @Test
    void anOpenPostingGetsKeywordsRankedAgainstTheOpenPostings() throws Exception {
        jobs.upsertAll(List.of(
                posting("1", "Northwind", """
                        Requirements
                        - Product analytics for the growth surface
                        - Clear communication with stakeholders
                        Benefits
                        - Health insurance and dental
                        """),
                posting("2", "Contoso", "Requirements\n- Clear communication\n"),
                posting("3", "Fabrikam", "Requirements\n- Clear communication and SQL\n")));
        Cookie session = cookie(signIn("ann@example.com"));

        String body = mvc.perform(from(get("/api/jobs/gh-kw-1/keywords")).cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode tree = JSON.readTree(body);
        assertThat(tree.get("openPostings").asInt()).isEqualTo(3);
        List<String> phrases = tree.get("keywords").findValuesAsText("phrase");
        assertThat(phrases).contains("Product analytics", "clear communication", "growth surface")
                .noneMatch(p -> p.contains("insurance") || p.contains("northwind") || p.contains("seattle"));
        assertThat(phrases.indexOf("clear communication")).isGreaterThan(phrases.indexOf("Product analytics"));
        assertThat(tree.get("keywords").get(0).get("kind").asText()).isEqualTo("skill");
    }

    @Test
    void anUnknownOrClosedPostingIsTheTextEndpoints404AndAnAnonymousCallerA401() throws Exception {
        jobs.upsertAll(List.of(posting("9", "Northwind", "Requirements\n- Product analytics\n")));
        jdbc.getJdbcTemplate().update("UPDATE job SET closed_at = now() WHERE id = 'gh-kw-9'");
        Cookie session = cookie(signIn("ann@example.com"));

        for (String id : new String[] {"no-such-job", "gh-kw-9"}) {
            mvc.perform(from(get("/api/jobs/{id}/keywords", id)).cookie(session))
                    .andExpect(status().isNotFound()).andExpect(content().json("{\"error\":\"not_found\"}", true));
        }
        mvc.perform(from(get("/api/jobs/no-such-job/keywords")))
                .andExpect(status().isUnauthorized()).andExpect(content().json("{\"error\":\"unauthenticated\"}", true));
    }

    @Test
    void theRequestBudgetApplies() throws Exception {
        Cookie session = cookie(signIn("ann@example.com"));
        for (int i = 0; i < 30; i++) {
            mvc.perform(from(get("/api/jobs/no-such-job/keywords")).cookie(session)).andExpect(status().isNotFound());
        }
        mvc.perform(from(get("/api/jobs/no-such-job/keywords")).cookie(session))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
    }

    @Test
    void wildcardsInATermMeanThemselves() {
        jobs.upsertAll(List.of(
                posting("a", "Co", "We use abc daily"),
                posting("b", "Co", "Rust and Go, 100 percent, cross-functional and A/B tests"),
                posting("c", "Co", "Analytics is fun")));

        PostingKeywordStore.Frequencies f = store.documentFrequencies(
                List.of("a_c", "abc", "%", "a%c", "rust", "analytic", "cross functional", "a b test", "x' OR '1'='1"));

        assertThat(f.open()).isEqualTo(3);
        // As LIKE wildcards "_" would match the "b" of "abc" and "%" every posting.
        assertThat(f.df().get("a_c")).isZero();
        assertThat(f.df().get("a%c")).isZero();
        assertThat(f.df().get("%")).isZero();
        assertThat(f.df().get("abc")).isEqualTo(1);
        assertThat(f.df().get("x' OR '1'='1")).isZero();
        // Case does not matter, a hyphen or a slash is a space, and a term may end inside a word (plurals).
        assertThat(f.df().get("rust")).isEqualTo(1);
        assertThat(f.df().get("analytic")).isEqualTo(1);
        assertThat(f.df().get("cross functional")).isEqualTo(1);
        assertThat(f.df().get("a b test")).isEqualTo(1);
    }
}
