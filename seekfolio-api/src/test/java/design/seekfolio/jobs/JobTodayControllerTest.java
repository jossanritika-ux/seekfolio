package design.seekfolio.jobs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.jobs.JobResponse.Item;
import design.seekfolio.shared.ApiErrorAdvice;
import design.seekfolio.shared.RateLimit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code POST /api/jobs/today} ({@link JobTodayController}): the "Popping up now" ladder on the cases the site's
 * {@code today-ladder.js} runs too (seekfolio-site/tests/today-ladder.test.mjs), the top five by fit, deal-breakers and
 * hidden postings, no read of the store beyond the list's own, the request budget and a 400 for a bad body.
 */
class JobTodayControllerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ORIGIN = "http://localhost:8080";
    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Path CASES = Path.of("src/test/resources/today-ladder-cases.json");
    private static final List<Place> WA = List.of(new Place("US", "Washington", "Seattle"));

    private JobRepository jobs;
    private AtomicInteger reads;
    private List<Job> open;

    @BeforeEach
    void setUp() {
        jobs = mock(JobRepository.class);
        reads = new AtomicInteger();
        open = new ArrayList<>();
        doAnswer(invocation -> {
            reads.incrementAndGet();
            return List.copyOf(open);
        }).when(jobs).findAllOpen();
    }

    // ---- the ladder, the same cases as the site's -----------------------------------------------

    @Test
    void theLadderPicksTheSameStepAndPostingsAsTodayLadderJs() throws IOException {
        JsonNode file = JSON.readTree(Files.readString(CASES));
        Instant now = Instant.parse(file.get("now").asText());
        assertThat(file.get("cases")).hasSizeGreaterThanOrEqualTo(10);
        for (JsonNode c : file.get("cases")) {
            List<Item> items = new ArrayList<>();
            for (JsonNode job : c.get("jobs")) {
                items.add(JSON.treeToValue(job, Item.class));
            }
            JobTodayController.Popping popping = JobTodayController.popping(items, query(c.get("state")), now);
            List<String> expected = new ArrayList<>();
            c.get("ids").forEach(id -> expected.add(id.asText()));
            assertThat(popping.step()).as(c.get("name").asText()).isEqualTo(c.get("step").asText());
            assertThat(popping.items()).extracting(Item::id).as(c.get("name").asText()).isEqualTo(expected);
        }
    }

    /** The search body the site sends for one case's visitor. */
    private static JobSearch.Query query(JsonNode state) {
        List<String> titles = new ArrayList<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = state.get("titles").fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> title = it.next();
            if (title.getValue().asBoolean()) {
                titles.add(title.getKey());
            }
        }
        List<String> hidden = new ArrayList<>();
        state.get("hidden").forEach(id -> hidden.add(id.asText()));
        JsonNode more = state.get("moreRules");
        JobSearch.Rules rules = new JobSearch.Rules(null, null, null, null, List.of(), false,
                more.path("onsite").asBoolean(), more.path("nosalary").asBoolean(), more.path("agency").asBoolean());
        return new JobSearch.Query(titles, null, state.get("country").asText(), state.get("region").asText(),
                state.get("city").asText(), null, null, null, null, hidden, rules);
    }

    @Test
    void atMost24PostingsNewestFirst() {
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            items.add(item("j" + i, "Product Designer", NOW.minus(Duration.ofMinutes(10 + i))));
        }
        JobTodayController.Popping popping = JobTodayController.popping(items,
                new JobSearch.Query(List.of("Product Designer"), null, "US", null, null, null, null, null, null, null, null), NOW);
        assertThat(popping.step()).isEqualTo("24h");
        assertThat(popping.items()).hasSize(24).first().extracting(Item::id).isEqualTo("j0");
    }

    // ---- the endpoint ---------------------------------------------------------------------------

    @Test
    void theTopFiveAreTheMostRulesFitFirstAsTheJobsPageSortsThemAndDealBreakersAndHiddenStayOut() throws Exception {
        Instant posted = NOW.minus(Duration.ofHours(3));
        open.add(job("staff", "Staff Product Designer", "Remote", posted, Salary.of(200_000, 250_000, "USD", PayPeriod.YEAR)));
        open.add(job("senior-paid", "Senior Product Designer", "Remote", posted.minusSeconds(60), Salary.of(200_000, 250_000, "USD", PayPeriod.YEAR)));
        open.add(job("senior-low", "Senior Product Designer", "Remote", posted.minusSeconds(120), Salary.of(50_000, 60_000, "USD", PayPeriod.YEAR)));
        open.add(job("senior-onsite", "Senior Product Designer", "On-site", posted.minusSeconds(30), Salary.of(200_000, 250_000, "USD", PayPeriod.YEAR)));
        open.add(job("senior-new", "Senior Product Designer", "Remote", posted.plusSeconds(60), Salary.of(200_000, 250_000, "USD", PayPeriod.YEAR)));
        open.add(job("plain", "Product Designer", "Remote", posted, Salary.of(200_000, 250_000, "USD", PayPeriod.YEAR)));
        open.add(job("hidden", "Senior Product Designer", "Remote", posted.plusSeconds(120), Salary.of(200_000, 250_000, "USD", PayPeriod.YEAR)));
        open.add(job("unpaid", "Senior Product Designer", "Remote", posted, null));
        open.add(job("engineer", "Senior Software Engineer", "Remote", posted, Salary.of(200_000, 250_000, "USD", PayPeriod.YEAR)));
        String body = """
                {"titles":["Product Designer"],"country":"US","region":"","city":"","hidden":["hidden"],
                 "q":"ignored","sort":"newest","page":3,"pageSize":1,"sinceHours":1,
                 "rules":{"level":"Senior","years":5,"location":"Remote only","salaryFloor":150000,"skills":[],
                          "sponsorNeeded":false,"hideOnsite":false,"hideNoSalary":true,"hideAgencies":false}}""";

        JsonNode today = today(mvc(controller(30)), body);

        assertThat(names(today)).containsExactly("fetchedAt", "popping", "top");
        List<String> top = new ArrayList<>();
        today.get("top").forEach(job -> top.add(job.get("id").asText()));
        // Three rules fit (level, location, salary), newest first; then two fit and none miss (no level in the title);
        // then two fit and one misses, newest first, so the oldest of those ("senior-low") is the sixth.
        assertThat(top).containsExactly("senior-new", "senior-paid", "plain", "staff", "senior-onsite");
        assertThat(top).doesNotContain("hidden", "unpaid", "engineer");
        JsonNode first = today.get("top").get(0);
        assertThat(first.has("text")).isFalse();
        assertThat(first.get("logoDomain").isNull()).isTrue();
        assertThat(names(first)).contains("id", "title", "company", "logoDomain", "posted", "location", "signals", "salary");

        assertThat(today.get("popping").get("step").asText()).isEqualTo("24h");
        List<String> popping = new ArrayList<>();
        today.get("popping").get("items").forEach(job -> popping.add(job.get("id").asText()));
        assertThat(popping).containsExactly("senior-new", "staff", "plain", "senior-onsite", "senior-paid", "senior-low");
    }

    @Test
    void theListIsReadFromTheStoreOnceAndParsedOnlyWhenItChanges() throws Exception {
        open.add(job("a", "Product Designer", "Remote", NOW.minus(Duration.ofHours(2)), null));
        MockMvc mvc = mvc(controller(30));
        String body = "{\"titles\":[\"Product Designer\"]}";
        for (int i = 0; i < 3; i++) {
            assertThat(today(mvc, body).get("top").get(0).get("id").asText()).isEqualTo("a");
        }
        assertThat(reads.get()).as("the list's own read, kept in memory").isEqualTo(1);
    }

    @Test
    void theRequestBudgetApplies() throws Exception {
        MockMvc mvc = mvc(controller(2));
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/jobs/today").with(from("203.0.113.9")).contentType("application/json").content("{}"))
                    .andExpect(status().isOk());
        }
        mvc.perform(post("/api/jobs/today").with(from("203.0.113.9")).contentType("application/json").content("{}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists(HttpHeaders.RETRY_AFTER));
        mvc.perform(post("/api/jobs/today").with(from("203.0.113.10")).contentType("application/json").content("{}"))
                .andExpect(status().isOk());
    }

    @Test
    void aBadBodyIsA400() throws Exception {
        MockMvc mvc = mvc(controller(30));
        for (String bad : List.of("not json", "{\"rules\":{\"hideAgencies\":[true]}}",
                "{\"rules\":{\"skills\":[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\"]}}", "{\"titles\":{\"x\":1}}")) {
            mvc.perform(post("/api/jobs/today").with(from("203.0.113.9")).contentType("application/json").content(bad))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/jobs/today").with(from("203.0.113.9")).contentType("application/json"))
                .andExpect(status().isBadRequest());
    }

    // ---- helpers --------------------------------------------------------------------------------

    private JobTodayController controller(int burst) {
        ApiProperties properties = new ApiProperties(ORIGIN, false, "", "", Duration.ofMinutes(1), new RateLimit(burst, 60));
        CrawlStatusRepository statuses = new CrawlStatusRepository() {
            @Override
            public void save(CrawlStatus saved) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<CrawlStatus> find() {
                return Optional.of(new CrawlStatus(Instant.parse("2026-12-27T09:00:00Z"), List.of()));
            }
        };
        // The list has a budget of its own; a large one, so only the Today budget is under test.
        ApiProperties listProperties = new ApiProperties(ORIGIN, false, "", "", Duration.ofMinutes(1), new RateLimit(1000, 60));
        return new JobTodayController(new JobApiController(jobs, statuses, listProperties, CLOCK), properties, CLOCK);
    }

    private static MockMvc mvc(JobTodayController controller) {
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ApiErrorAdvice())
                .addPlaceholderValue("seekfolio.api.cors-origin", ORIGIN).build();
    }

    private static JsonNode today(MockMvc mvc, String body) throws Exception {
        return JSON.readTree(mvc.perform(post("/api/jobs/today").with(from("203.0.113.9")).contentType("application/json")
                .content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private static RequestPostProcessor from(String address) {
        return (MockHttpServletRequest request) -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private static TreeSet<String> names(JsonNode node) {
        TreeSet<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static Item item(String id, String title, Instant posted) {
        return Item.from(job(id, title, "Remote", posted, null), null, JobSignals.of(""));
    }

    private static Job job(String id, String title, String workplace, Instant posted, Salary salary) {
        return Job.of(id, "greenhouse:co", id, "Co " + id, title, "Seattle, WA", workplace, false, "US", List.of("US"), WA,
                posted, PostedPrecision.TIMESTAMP, "https://example.com/" + id, "text", salary, null,
                Instant.parse("2026-12-01T00:00:00Z"), NOW, null);
    }
}
