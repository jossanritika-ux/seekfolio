package design.seekfolio.jobs;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.shared.RateLimit;
import design.seekfolio.shared.SignedInUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The wire contract of {@code GET /api/jobs/{id}/keywords} ({@link JobKeywordsController}), which
 * {@code tailor-keywords.js} reads: the field set, the 400/404 bodies of {@code GET /api/jobs/{id}}, the
 * ETag and the request budget. The security chain (401 for an anonymous caller) is covered by
 * {@code JobKeywordsIT}.
 */
class JobKeywordsContractTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ORIGIN = "http://localhost:8080";

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Map<String, PostingKeywordStore.Posting> postings = Map.of("gh-northwind-1",
                new PostingKeywordStore.Posting("Northwind", "Seattle, WA", PostingKeywordsTest.POSTING));
        PostingKeywordStore store = new PostingKeywordStore() {
            @Override
            public Optional<Posting> findOpen(String id) {
                return Optional.ofNullable(postings.get(id));
            }

            @Override
            public Frequencies documentFrequencies(List<String> terms) {
                // A synthetic table: generic words are in most postings, specific phrases in few.
                Map<String, Integer> df = new HashMap<>();
                Map<String, Integer> known = Map.of("product analytics", 40, "sql", 900, "figma", 1500,
                        "design system", 1100, "a b testing", 600, "clear communication", 2500, "product design", 3000);
                terms.forEach(t -> df.put(t, known.getOrDefault(t, 200)));
                return new Frequencies(8300, df);
            }
        };
        Clock clock = Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC);
        ApiProperties properties = new ApiProperties(ORIGIN, false, "", "", Duration.ofMinutes(1), new RateLimit(3, 1));
        JobKeywordsController controller = new JobKeywordsController(
                new KeywordService(store, new KeywordProperties(60, 20, Duration.ofHours(6), 1000, 10), clock), properties, clock);
        mvc = MockMvcBuilders.standaloneSetup(controller).addPlaceholderValue("seekfolio.api.cors-origin", ORIGIN).build();
    }

    @Test
    void anOpenPostingGetsItsRankedKeywords() throws Exception {
        MvcResult result = mvc.perform(get("/api/jobs/gh-northwind-1/keywords").with(from("10.0.0.1")))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/json"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache"))
                .andReturn();
        JsonNode body = JSON.readTree(result.getResponse().getContentAsByteArray());
        assertThat(fields(body)).containsExactlyInAnyOrder("keywords", "openPostings");
        assertThat(body.get("openPostings").asInt()).isEqualTo(8300);
        JsonNode keywords = body.get("keywords");
        assertThat(keywords.size()).isBetween(1, 20);
        double previous = 1.0;
        for (JsonNode k : keywords) {
            assertThat(fields(k)).containsExactlyInAnyOrder("phrase", "score", "section", "kind", "aliases");
            assertThat(k.get("kind").asText()).isIn("skill", "phrase");
            assertThat(k.get("aliases").isArray()).isTrue();
            assertThat(k.get("section").asText()).isIn("required", "preferred", "other");
            assertThat(k.get("score").asDouble()).isBetween(0.0, previous);
            previous = k.get("score").asDouble();
        }
        assertThat(keywords.get(0).get("score").asDouble()).isEqualTo(1.0);
        List<String> phrases = keywords.findValuesAsText("phrase");
        assertThat(phrases.get(0)).isEqualTo("Product analytics");
        assertThat(phrases).contains("SQL", "Figma", "Cohort analysis")
                .noneMatch(p -> p.contains("northwind") || p.contains("insurance") || p.contains("equal"));
        System.out.println("synthetic keywords: " + result.getResponse().getContentAsString());
    }

    @Test
    void anUnknownIdIsTheSame404AndABadIdThe400OfTheTextEndpoint() throws Exception {
        mvc.perform(get("/api/jobs/no-such-job/keywords").with(from("10.0.0.2")))
                .andExpect(status().isNotFound()).andExpect(content().json("{\"error\":\"not_found\"}", true));
        mvc.perform(get("/api/jobs/{id}/keywords", "bad id!").with(from("10.0.0.2")))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"error\":\"bad_id\"}", true));
    }

    @Test
    void theEtagIsHonoured() throws Exception {
        String etag = mvc.perform(get("/api/jobs/gh-northwind-1/keywords").with(from("10.0.0.3")))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).startsWith("W/\"");
        mvc.perform(get("/api/jobs/gh-northwind-1/keywords").with(from("10.0.0.3")).header(HttpHeaders.IF_NONE_MATCH, etag))
                .andExpect(status().isNotModified());
    }

    @Test
    void theRequestBudgetAppliesPerAddressAndPerUser() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/api/jobs/gh-northwind-1/keywords").with(from("10.0.0.4"))).andExpect(status().isOk());
        }
        mvc.perform(get("/api/jobs/gh-northwind-1/keywords").with(from("10.0.0.4")))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists(HttpHeaders.RETRY_AFTER));
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/api/jobs/no-such-job/keywords").with(from("10.0.1." + i)).with(signedInAs("u1")))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/jobs/no-such-job/keywords").with(from("10.0.1.9")).with(signedInAs("u1")))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void aScanThatCannotRunIsStillA200WithTheShapeTheBrowserExpects() throws Exception {
        MockMvc degraded = withStore(new PostingKeywordStore() {
            @Override
            public Optional<Posting> findOpen(String id) {
                return Optional.of(new Posting("Northwind", "Seattle, WA", PostingKeywordsTest.POSTING));
            }

            @Override
            public Frequencies documentFrequencies(List<String> terms) {
                throw new ScanUnavailableException("scan rejected: what=keyword-frequencies rejectedSoFar=1");
            }
        });

        MvcResult result = degraded.perform(get("/api/jobs/gh-northwind-1/keywords").with(from("10.0.2.1")))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/json"))
                .andReturn();

        JsonNode body = JSON.readTree(result.getResponse().getContentAsByteArray());
        assertThat(fields(body)).as("the same field set, so tailor-keywords.js parses it")
                .containsExactlyInAnyOrder("keywords", "openPostings");
        assertThat(body.get("keywords")).isEmpty();
        assertThat(body.get("openPostings").asInt()).isZero();
    }

    /** The same controller wiring as {@link #setUp}, over a store the test supplies. */
    private static MockMvc withStore(PostingKeywordStore store) {
        Clock clock = Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC);
        ApiProperties properties = new ApiProperties(ORIGIN, false, "", "", Duration.ofMinutes(1), new RateLimit(3, 1));
        JobKeywordsController controller = new JobKeywordsController(
                new KeywordService(store, new KeywordProperties(60, 20, Duration.ofHours(6), 1000, 10), clock),
                properties, clock);
        return MockMvcBuilders.standaloneSetup(controller)
                .addPlaceholderValue("seekfolio.api.cors-origin", ORIGIN).build();
    }

    private static Set<String> fields(JsonNode node) {
        Set<String> out = new java.util.HashSet<>();
        node.fieldNames().forEachRemaining(out::add);
        return out;
    }

    private static RequestPostProcessor from(String address) {
        return (MockHttpServletRequest request) -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private static RequestPostProcessor signedInAs(String userId) {
        return (MockHttpServletRequest request) -> {
            request.setAttribute(SignedInUser.ID_ATTRIBUTE, userId);
            return request;
        };
    }
}
