package design.seekfolio.jobs;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.shared.ClientAddress;
import design.seekfolio.shared.RateLimit;
import design.seekfolio.shared.SignedInUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The automated guard on the frontend contract (spec §4.1): the exact field set {@code live.js}
 * consumes plus the additive {@code pay} and {@code country}, how money, dates and absent values are
 * written, and the behaviour around the body (empty store, stale crawl, ETag, rate limit, CORS).
 */
class JobApiContractTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ORIGIN = "http://localhost:8080";
    private static final String CLIENT_HEADER = "X-Seekfolio-Client-Address";
    private static final String PROXY_SECRET = "test-proxy-secret";
    private static final Instant CRAWLED = Instant.parse("2026-12-19T22:14:03Z");
    private static final Instant POSTED = Instant.parse("2026-12-18T09:00:00Z");

    private static final Set<String> TOP_LEVEL = Set.of("fetchedAt", "boardCount", "failedSources", "jobs");
    private static final Set<String> JOB_FIELDS = Set.of(
            "id", "company", "title", "location", "workplace", "foreign", "country", "countries", "places", "posted", "postedPrecision",
            "url", "signals", "salary", "pay", "logoDomain");

    private JobRepository jobs;
    private Optional<CrawlStatus> status;
    private AtomicInteger jobReads;
    private RuntimeException storeFailure;
    private TestClock clock;

    @BeforeEach
    void setUp() {
        clock = new TestClock(Instant.parse("2026-12-19T22:20:00Z"));
        jobs = mock(JobRepository.class);
        jobReads = new AtomicInteger();
        storeFailure = null;
        status = Optional.of(new CrawlStatus(CRAWLED, List.of()));
        open(job("gh-figma-1", "greenhouse:figma", "Figma", POSTED, PostedPrecision.TIMESTAMP,
                Salary.of(150_000, 190_000, "USD", PayPeriod.YEAR)));
    }

    // ---- the contract ------------------------------------------------------------------------

    @Test
    void responseContainsExactlyTheFieldsLiveJsConsumes() throws Exception {
        JsonNode body = fetch(controller(30));

        assertThat(names(body)).isEqualTo(new TreeSet<>(TOP_LEVEL));
        JsonNode job = body.get("jobs").get(0);
        assertThat(names(job)).isEqualTo(new TreeSet<>(JOB_FIELDS));
        assertThat(names(job.get("salary"))).containsExactly("max", "min");
        assertThat(names(job.get("pay"))).containsExactly("currency", "max", "min", "period");

        assertThat(job.get("id").asText()).isEqualTo("gh-figma-1");
        assertThat(job.get("company").asText()).isEqualTo("Figma");
        assertThat(job.get("foreign").isBoolean()).isTrue();
        assertThat(job.has("text")).as("the list carries no posting text").isFalse();
        assertThat(names(job.get("signals"))).containsExactly("skills", "sponsorship", "yearsRequired");
        assertThat(job.get("signals").get("yearsRequired").isNull()).isTrue();
        assertThat(job.get("signals").get("skills")).isEmpty();
        assertThat(job.get("signals").get("sponsorship").isNull()).isTrue();
        assertThat(job.get("country").asText()).isEqualTo("US");
        assertThat(job.get("countries").isArray()).isTrue();
        assertThat(job.get("countries").get(0).asText()).isEqualTo("CA");
        assertThat(job.get("countries").get(1).asText()).isEqualTo("US");
        assertThat(job.get("places").isArray()).isTrue();
        assertThat(job.get("places").get(0).get("country").asText()).isEqualTo("US");
        assertThat(job.get("places").get(0).get("region").asText()).isEqualTo("California");
        assertThat(job.get("places").get(0).get("city").asText()).isEqualTo("San Francisco");
        assertThat(job.get("places").get(1).has("region")).isTrue();
        assertThat(job.get("places").get(1).get("region").isNull()).isTrue();
        assertThat(job.get("places").get(1).get("city").isNull()).isTrue();
        assertThat(names(job.get("places").get(0))).containsExactly("city", "country", "region");
        assertThat(job.get("postedPrecision").asText()).isEqualTo("TIMESTAMP");
        assertThat(body.get("boardCount").asInt()).isZero();
        assertThat(body.get("fetchedAt").asText()).isEqualTo("2026-12-19T22:14:03Z");
    }

    @Test
    void signalsAreWorkedOutFromTheStoredTextAndTheTextStaysOutOfTheList() throws Exception {
        open(jobWithText("a", "We want 5+ years of design experience with Figma and prototyping. We will not sponsor visas."));

        String raw = raw(controller(30));
        JsonNode signals = JSON.readTree(raw).get("jobs").get(0).get("signals");

        assertThat(signals.get("yearsRequired").asInt()).isEqualTo(5);
        assertThat(signals.get("skills").toString()).isEqualTo("[\"Figma\",\"Prototyping\"]");
        assertThat(signals.get("sponsorship").asText()).isEqualTo("no");
        assertThat(raw).doesNotContain("We want 5+ years");
    }

    @Test
    void nothingInternalIsExposed() throws Exception {
        String raw = raw(controller(30));
        for (String leaked : List.of("closedAt", "contentHash", "sourceJobId", "source\"", "firstSeenAt", "lastSeenAt",
                "sourceUpdatedAt", "descriptionText", "foreignOnly", "greenhouse:figma")) {
            assertThat(raw).as(leaked).doesNotContain(leaked);
        }
    }

    @Test
    void salaryAndPayAreNullNotAbsentWhenUnstated() throws Exception {
        open(job("gh-figma-1", "greenhouse:figma", "Figma", POSTED, PostedPrecision.TIMESTAMP, null));

        JsonNode job = fetch(controller(30)).get("jobs").get(0);

        assertThat(job.has("salary")).isTrue();
        assertThat(job.get("salary").isNull()).isTrue();
        assertThat(job.has("pay")).isTrue();
        assertThat(job.get("pay").isNull()).isTrue();
    }

    @Test
    void logoDomainIsTheBoardsConfiguredValueAndNullNotAbsentWhenTheBoardHasNone() throws Exception {
        open(job("a", "greenhouse:figma", "Figma", POSTED, PostedPrecision.TIMESTAMP, null),
                job("b", "greenhouse:nologo", "NoLogo", POSTED, PostedPrecision.TIMESTAMP, null));
        LogoDomains logos = source -> "greenhouse:figma".equals(source) ? "figma.com" : null;

        JsonNode jobs = fetch(new JobApiController(this.jobs, statusRepository(), properties(30, false), clock, logos))
                .get("jobs");

        assertThat(jobs.get(0).get("logoDomain").asText()).isEqualTo("figma.com");
        assertThat(jobs.get(1).has("logoDomain")).isTrue();
        assertThat(jobs.get(1).get("logoDomain").isNull()).isTrue();
    }

    @Test
    void boardCountIsTheNumberOfConfiguredBoardsAndPlacesAreAnEmptyArrayWhenUnknown() throws Exception {
        open(Job.of("a", "greenhouse:a", "a", "A", "T", "Europe", "Remote", false, null, List.of(), POSTED,
                PostedPrecision.TIMESTAMP, "https://x.example/1", "t", null, null, POSTED, POSTED, null));

        JsonNode body = fetch(new JobApiController(this.jobs, statusRepository(), properties(30, false), clock,
                LogoDomains.NONE, () -> 60));

        assertThat(body.get("boardCount").isInt()).isTrue();
        assertThat(body.get("boardCount").asInt()).isEqualTo(60);
        assertThat(body.get("jobs").get(0).get("places").isArray()).isTrue();
        assertThat(body.get("jobs").get(0).get("places")).isEmpty();
    }

    @Test
    void legacySalaryIsFilledOnlyForYearlyDollarsButPayCarriesEverything() throws Exception {
        open(job("a", "greenhouse:a", "A", POSTED, PostedPrecision.TIMESTAMP, Salary.of(150_000, 190_000, "USD", PayPeriod.YEAR)),
                job("b", "greenhouse:b", "B", POSTED, PostedPrecision.TIMESTAMP,
                        new Salary(new BigDecimal("22.5"), new BigDecimal("30"), "USD", PayPeriod.HOUR)),
                job("c", "greenhouse:c", "C", POSTED, PostedPrecision.TIMESTAMP, Salary.of(1_800_000, 2_400_000, "INR", PayPeriod.YEAR)),
                job("d", "greenhouse:d", "D", POSTED, PostedPrecision.TIMESTAMP, Salary.of(90_000, 110_000, "EUR", PayPeriod.UNSPECIFIED)));

        JsonNode jobs = fetch(controller(30)).get("jobs");

        assertThat(jobs.get(0).get("salary").get("min").isNumber()).isTrue();
        assertThat(jobs.get(0).get("salary").get("min").decimalValue()).isEqualByComparingTo("150000");
        assertThat(jobs.get(0).get("pay").get("period").asText()).isEqualTo("YEAR");
        for (int i = 1; i < 4; i++) {
            assertThat(jobs.get(i).get("salary").isNull()).as("job %d legacy salary", i).isTrue();
            assertThat(jobs.get(i).get("pay").isNull()).isFalse();
        }
        assertThat(jobs.get(1).get("pay").get("currency").asText()).isEqualTo("USD");
        assertThat(jobs.get(1).get("pay").get("period").asText()).isEqualTo("HOUR");
        assertThat(jobs.get(2).get("pay").get("currency").asText()).isEqualTo("INR");
        assertThat(jobs.get(3).get("pay").get("period").asText()).isEqualTo("UNSPECIFIED");
    }

    @Test
    void moneyIsAJsonNumberWithUpToTwoDecimalsAndNoExponent() throws Exception {
        open(job("a", "greenhouse:a", "A", POSTED, PostedPrecision.TIMESTAMP,
                new Salary(new BigDecimal("22.5"), new BigDecimal("1000000"), "USD", PayPeriod.HOUR)),
                job("b", "greenhouse:b", "B", POSTED, PostedPrecision.TIMESTAMP,
                        new Salary(new BigDecimal("19.99"), new BigDecimal("2500000000"), "JPY", PayPeriod.YEAR)));

        String raw = raw(controller(30));

        assertThat(raw).contains("\"pay\":{\"min\":22.5,\"max\":1000000,\"currency\":\"USD\",\"period\":\"HOUR\"}");
        assertThat(raw).contains("\"min\":19.99,\"max\":2500000000,");
        assertThat(raw).doesNotContainPattern("[0-9][eE][+-]?[0-9]");
        assertThat(raw).doesNotContain("\"22.5\"");
    }

    @Test
    void dateOnlyPostingIsADateStringAndATimestampIsAnInstant() throws Exception {
        open(job("a", "greenhouse:a", "A", Instant.parse("2026-12-18T00:00:00Z"), PostedPrecision.DATE, null),
                job("b", "greenhouse:b", "B", Instant.parse("2026-12-18T09:00:00.123456Z"), PostedPrecision.TIMESTAMP, null));

        JsonNode jobs = fetch(controller(30)).get("jobs");

        assertThat(jobs.get(0).get("posted").asText()).matches("\\d{4}-\\d{2}-\\d{2}").isEqualTo("2026-12-18");
        assertThat(jobs.get(0).get("postedPrecision").asText()).isEqualTo("DATE");
        assertThat(jobs.get(1).get("posted").asText()).isEqualTo("2026-12-18T09:00:00.123Z");
    }

    @Test
    void failedSourcesAreNamedByCompanyAsTheBannerShowsThem() throws Exception {
        status = Optional.of(new CrawlStatus(CRAWLED, List.of("greenhouse:figma", "greenhouse:lyft")));

        JsonNode body = fetch(controller(30));

        List<String> failed = new ArrayList<>();
        body.get("failedSources").forEach(n -> failed.add(n.asText()));
        assertThat(failed).containsExactly("Figma", "Lyft");
    }

    @Test
    void theSearchLeavesOutWhatTheDealBreakersHideAndOldClientsGetEverything() throws Exception {
        open(job("paid-hybrid", "greenhouse:figma", "Figma", POSTED, PostedPrecision.TIMESTAMP,
                        Salary.of(150_000, 190_000, "USD", PayPeriod.YEAR)),
                job("unpaid", "greenhouse:figma", "Figma", POSTED, PostedPrecision.TIMESTAMP, null),
                job("agency", "greenhouse:hays", "Hays", POSTED, PostedPrecision.TIMESTAMP,
                        Salary.of(150_000, 190_000, "USD", PayPeriod.YEAR)));
        MockMvc mvc = mvc(controller(30));
        String old = "{\"sort\":\"newest\",\"rules\":{\"level\":\"Senior\",\"skills\":[],\"sponsorNeeded\":false}}";
        String flags = "{\"sort\":\"newest\",\"rules\":{\"level\":\"Senior\",\"skills\":[],\"sponsorNeeded\":false,"
                + "\"hideOnsite\":true,\"hideNoSalary\":true,\"hideAgencies\":true}}";
        String notABoolean = "{\"rules\":{\"hideAgencies\":{\"on\":true}}}";

        assertThat(searchIds(mvc, old)).containsExactlyInAnyOrder("paid-hybrid", "unpaid", "agency");
        assertThat(searchIds(mvc, flags)).containsExactly("paid-hybrid");
        mvc.perform(post("/api/jobs/search").with(from("203.0.113.9")).contentType("application/json").content(notABoolean))
                .andExpect(status().isBadRequest());
    }

    private static List<String> searchIds(MockMvc mvc, String body) throws Exception {
        MvcResult result = mvc.perform(post("/api/jobs/search").with(from("203.0.113.9")).contentType("application/json")
                .content(body)).andExpect(status().isOk()).andReturn();
        List<String> ids = new ArrayList<>();
        JSON.readTree(result.getResponse().getContentAsByteArray()).get("jobs").forEach(j -> ids.add(j.get("id").asText()));
        return ids;
    }

    // ---- states ------------------------------------------------------------------------------

    @Test
    void emptyDatabaseReturns200WithEmptyJobsArray() throws Exception {
        open();
        status = Optional.empty();

        MockMvc mvc = mvc(controller(30));
        MvcResult result = mvc.perform(get("/api/jobs")).andExpect(status().isOk()).andReturn();

        JsonNode body = JSON.readTree(result.getResponse().getContentAsByteArray());
        assertThat(body.get("jobs").isArray()).isTrue();
        assertThat(body.get("jobs")).isEmpty();
        assertThat(body.get("failedSources").isArray()).isTrue();
        assertThat(body.has("fetchedAt")).isTrue();
        assertThat(body.get("fetchedAt").isNull()).isTrue();
    }

    @Test
    void staleCrawlStillServesLastGoodSnapshotWithTrueFetchedAt() throws Exception {
        JobApiController controller = controller(30);
        String good = raw(controller);

        storeFailure = new IllegalStateException("connection refused to db.internal:5432");
        clock.advance(Duration.ofHours(6));

        assertThat(raw(controller)).isEqualTo(good);
        assertThat(JSON.readTree(good).get("fetchedAt").asText()).isEqualTo("2026-12-19T22:14:03Z");
    }

    @Test
    void storeFailureBeforeAnyGoodSnapshotIsAServerError() throws Exception {
        storeFailure = new IllegalStateException("down");

        MockMvc mvc = mvc(controller(30));

        assertThatThrownBy(() -> mvc.perform(get("/api/jobs"))).hasRootCauseMessage("down");
    }

    @Test
    void bodyIsRebuiltOnlyWhenTheCrawlChanged() throws Exception {
        JobApiController controller = controller(30);
        MockMvc mvc = mvc(controller);

        mvc.perform(get("/api/jobs")).andExpect(status().isOk());
        mvc.perform(get("/api/jobs")).andExpect(status().isOk());
        assertThat(jobReads).hasValue(1);

        open(job("gh-figma-2", "greenhouse:figma", "Figma", POSTED, PostedPrecision.TIMESTAMP, null));
        status = Optional.of(new CrawlStatus(CRAWLED.plusSeconds(1800), List.of()));
        JsonNode body = JSON.readTree(mvc.perform(get("/api/jobs")).andReturn().getResponse().getContentAsByteArray());

        assertThat(jobReads).hasValue(2);
        assertThat(body.get("jobs").get(0).get("id").asText()).isEqualTo("gh-figma-2");
        assertThat(body.get("fetchedAt").asText()).isEqualTo("2026-12-19T22:44:03Z");
    }

    @Test
    void cachedBodyIsNotKeptPastTheMaxAge() throws Exception {
        MockMvc mvc = mvc(controller(30));
        mvc.perform(get("/api/jobs"));
        clock.advance(Duration.ofMinutes(2));
        mvc.perform(get("/api/jobs"));

        assertThat(jobReads).hasValue(2);
    }

    // ---- ETag --------------------------------------------------------------------------------

    @Test
    void respondsWithEtagAndHonoursIfNoneMatch() throws Exception {
        MockMvc mvc = mvc(controller(30));

        MvcResult first = mvc.perform(get("/api/jobs")).andExpect(status().isOk())
                .andExpect(header().exists(HttpHeaders.ETAG)).andReturn();
        String etag = first.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).matches("W/\"[0-9a-f]{64}\"");

        MvcResult notModified = mvc.perform(get("/api/jobs").header(HttpHeaders.IF_NONE_MATCH, etag))
                .andExpect(status().isNotModified()).andReturn();
        assertThat(notModified.getResponse().getContentAsByteArray()).isEmpty();
        assertThat(notModified.getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo(etag);

        mvc.perform(get("/api/jobs").header(HttpHeaders.IF_NONE_MATCH, "\"other\", " + etag)).andExpect(status().isNotModified());
        mvc.perform(get("/api/jobs").header(HttpHeaders.IF_NONE_MATCH, "\"other\"")).andExpect(status().isOk());
    }

    @Test
    void etagChangesWhenTheBodyChanges() throws Exception {
        MockMvc mvc = mvc(controller(30));
        String before = mvc.perform(get("/api/jobs")).andReturn().getResponse().getHeader(HttpHeaders.ETAG);

        status = Optional.of(new CrawlStatus(CRAWLED.plusSeconds(1800), List.of()));
        String after = mvc.perform(get("/api/jobs")).andReturn().getResponse().getHeader(HttpHeaders.ETAG);

        assertThat(after).isNotEqualTo(before);
    }

    // ---- rate limit --------------------------------------------------------------------------

    @Test
    void rejectsRequestsOverThePerIpRateLimit() throws Exception {
        MockMvc mvc = mvc(controller(2));

        mvc.perform(get("/api/jobs").with(from("203.0.113.5"))).andExpect(status().isOk());
        mvc.perform(get("/api/jobs").with(from("203.0.113.5"))).andExpect(status().isOk());
        MvcResult limited = mvc.perform(get("/api/jobs").with(from("203.0.113.5"))).andExpect(status().isTooManyRequests()).andReturn();

        assertThat(Long.parseLong(limited.getResponse().getHeader(HttpHeaders.RETRY_AFTER))).isPositive();
        mvc.perform(get("/api/jobs").with(from("203.0.113.6"))).andExpect(status().isOk());
    }

    @Test
    void aSignedInUserHasABudgetOfTheirOwnAcrossAddresses() throws Exception {
        MockMvc mvc = mvc(controller(2));

        mvc.perform(get("/api/jobs").with(from("203.0.113.5")).with(signedInAs("user-a"))).andExpect(status().isOk());
        mvc.perform(get("/api/jobs").with(from("203.0.113.6")).with(signedInAs("user-a"))).andExpect(status().isOk());
        MvcResult limited = mvc.perform(get("/api/jobs").with(from("203.0.113.7")).with(signedInAs("user-a")))
                .andExpect(status().isTooManyRequests()).andReturn();

        assertThat(Long.parseLong(limited.getResponse().getHeader(HttpHeaders.RETRY_AFTER))).isPositive();
        mvc.perform(get("/api/jobs/gh-figma-1").with(from("203.0.113.8")).with(signedInAs("user-a")))
                .andExpect(status().isTooManyRequests());
        mvc.perform(get("/api/jobs").with(from("203.0.113.9")).with(signedInAs("user-b"))).andExpect(status().isOk());
    }

    @Test
    void theAddressBudgetStillAppliesToSeveralUsersOnOneAddress() throws Exception {
        MockMvc mvc = mvc(controller(2));

        mvc.perform(get("/api/jobs").with(from("203.0.113.5")).with(signedInAs("user-a"))).andExpect(status().isOk());
        mvc.perform(get("/api/jobs").with(from("203.0.113.5")).with(signedInAs("user-b"))).andExpect(status().isOk());
        mvc.perform(get("/api/jobs").with(from("203.0.113.5")).with(signedInAs("user-c"))).andExpect(status().isTooManyRequests());
    }

    @Test
    void forwardedForIsIgnoredUnlessTrusted() throws Exception {
        MockMvc mvc = mvc(controller(1));

        mvc.perform(get("/api/jobs").with(from("10.0.0.1")).header("X-Forwarded-For", "198.51.100.1")).andExpect(status().isOk());
        mvc.perform(get("/api/jobs").with(from("10.0.0.1")).header("X-Forwarded-For", "198.51.100.2")).andExpect(status().isTooManyRequests());
    }

    @Test
    void trustedForwardedForSeparatesClientsBehindTheProxy() throws Exception {
        MockMvc mvc = mvc(new JobApiController(jobs, statusRepository(), properties(1, true), clock));

        mvc.perform(get("/api/jobs").with(from("10.0.0.1")).header("X-Forwarded-For", "spoofed, 198.51.100.1")).andExpect(status().isOk());
        mvc.perform(get("/api/jobs").with(from("10.0.0.1")).header("X-Forwarded-For", "other, 198.51.100.1")).andExpect(status().isTooManyRequests());
        mvc.perform(get("/api/jobs").with(from("10.0.0.1")).header("X-Forwarded-For", "198.51.100.2")).andExpect(status().isOk());
    }

    @Test
    void theGuardedHeaderSeparatesClientsBehindTwoProxies() throws Exception {
        // Both proxies have appended a hop, so X-Forwarded-For ends at the inner proxy, not the client:
        // without the guarded header every visitor would share one budget.
        MockMvc mvc = mvc(new JobApiController(jobs, statusRepository(),
                properties(1, true, CLIENT_HEADER, PROXY_SECRET), clock));

        mvc.perform(get("/api/jobs").with(from("10.0.0.1")).header("X-Forwarded-For", "198.51.100.1")
                .header(ClientAddress.PROXY_SECRET_HEADER, PROXY_SECRET)
                .header(CLIENT_HEADER, "203.0.113.1")).andExpect(status().isOk());
        mvc.perform(get("/api/jobs").with(from("10.0.0.1")).header("X-Forwarded-For", "198.51.100.1")
                .header(ClientAddress.PROXY_SECRET_HEADER, PROXY_SECRET)
                .header(CLIENT_HEADER, "203.0.113.2")).andExpect(status().isOk());
        mvc.perform(get("/api/jobs").with(from("10.0.0.1")).header("X-Forwarded-For", "198.51.100.1")
                .header(ClientAddress.PROXY_SECRET_HEADER, PROXY_SECRET)
                .header(CLIENT_HEADER, "203.0.113.1")).andExpect(status().isTooManyRequests());
    }

    @Test
    void theGuardedHeaderWithoutTheSecretCannotChooseItsOwnBudget() throws Exception {
        MockMvc mvc = mvc(new JobApiController(jobs, statusRepository(),
                properties(1, true, CLIENT_HEADER, PROXY_SECRET), clock));

        // Same inner-proxy hop, different claimed client, no (or a wrong) secret: one shared budget.
        mvc.perform(get("/api/jobs").with(from("10.0.0.1")).header("X-Forwarded-For", "198.51.100.1")
                .header(CLIENT_HEADER, "203.0.113.1")).andExpect(status().isOk());
        mvc.perform(get("/api/jobs").with(from("10.0.0.1")).header("X-Forwarded-For", "198.51.100.1")
                .header(ClientAddress.PROXY_SECRET_HEADER, "wrong")
                .header(CLIENT_HEADER, "203.0.113.2")).andExpect(status().isTooManyRequests());
    }

    @Test
    void theLimitRefillsOverTime() throws Exception {
        MockMvc mvc = mvc(controller(1));

        mvc.perform(get("/api/jobs")).andExpect(status().isOk());
        mvc.perform(get("/api/jobs")).andExpect(status().isTooManyRequests());
        clock.advance(Duration.ofSeconds(2));
        mvc.perform(get("/api/jobs")).andExpect(status().isOk());
    }

    // ---- CORS --------------------------------------------------------------------------------

    @Test
    void corsAllowsOnlyTheConfiguredOrigin() throws Exception {
        MockMvc mvc = mvc(controller(30));

        mvc.perform(get("/api/jobs").header(HttpHeaders.ORIGIN, ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGIN));

        MvcResult foreign = mvc.perform(get("/api/jobs").header(HttpHeaders.ORIGIN, "https://evil.example"))
                .andExpect(status().isForbidden()).andReturn();
        assertThat(foreign.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
    }

    @Test
    void corsDeclarationIsGetOnlyAndTakenFromTheConfiguredOrigin() {
        CrossOrigin cors = JobApiController.class.getAnnotation(CrossOrigin.class);

        assertThat(cors.methods()).containsExactly(RequestMethod.GET);
        assertThat(cors.origins()).containsExactly("${seekfolio.api.cors-origin:http://localhost:8080}");
        assertThat(cors.allowCredentials()).isEmpty();
    }

    @Test
    void theApiOnlyAnswersGet() throws Exception {
        mvc(controller(30)).perform(post("/api/jobs")).andExpect(status().isMethodNotAllowed());
    }

    // ---- GET /api/jobs/{id} -------------------------------------------------------------------

    @Test
    void anOpenPostingsTextIsServedWithAnEtagAndNoCache() throws Exception {
        when(jobs.findOpenText("gh-figma-1")).thenReturn(Optional.of("Full \"text\"\nof the posting"));

        MvcResult result = mvc(controller(30)).perform(get("/api/jobs/gh-figma-1")).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache")).andReturn();

        JsonNode body = JSON.readTree(result.getResponse().getContentAsByteArray());
        assertThat(names(body)).containsExactly("id", "text");
        assertThat(body.get("id").asText()).isEqualTo("gh-figma-1");
        assertThat(body.get("text").asText()).isEqualTo("Full \"text\"\nof the posting");
        assertThat(result.getResponse().getContentType()).startsWith("application/json");
        assertThat(result.getResponse().getHeader(HttpHeaders.ETAG)).matches("W/\"[0-9a-f]{64}\"");
    }

    @Test
    void anUnknownOrClosedPostingIsNotFound() throws Exception {
        // the store answers empty for both: it only ever looks at open rows
        MvcResult result = mvc(controller(30)).perform(get("/api/jobs/gone-1")).andExpect(status().isNotFound()).andReturn();

        assertThat(result.getResponse().getContentAsString()).isEqualTo("{\"error\":\"not_found\"}");
        verify(jobs).findOpenText("gone-1");
    }

    @Test
    void aMalformedIdIsABadRequestAndNeverReachesTheStore() throws Exception {
        MockMvc mvc = mvc(controller(100));

        for (String id : List.of("a b", "..", "x'y", "a%3Bb", "a.b", "%E2%80%AE", "a".repeat(101), "id%00")) {
            MvcResult result = mvc.perform(get("/api/jobs/" + id)).andExpect(status().isBadRequest()).andReturn();
            assertThat(result.getResponse().getContentAsString()).as(id).isEqualTo("{\"error\":\"bad_id\"}");
        }
        mvc.perform(get("/api/jobs/{id}", "../etc")).andExpect(status().is4xxClientError());
        verify(jobs, never()).findOpenText(anyString());
    }

    @Test
    void aHundredCharacterIdIsAccepted() throws Exception {
        String id = "A-_z0".repeat(20);
        when(jobs.findOpenText(id)).thenReturn(Optional.of("t"));

        mvc(controller(30)).perform(get("/api/jobs/" + id)).andExpect(status().isOk());
    }

    @Test
    void aPostingsTextHonoursIfNoneMatch() throws Exception {
        when(jobs.findOpenText("gh-figma-1")).thenReturn(Optional.of("text"));
        MockMvc mvc = mvc(controller(30));
        String etag = mvc.perform(get("/api/jobs/gh-figma-1")).andReturn().getResponse().getHeader(HttpHeaders.ETAG);

        MvcResult notModified = mvc.perform(get("/api/jobs/gh-figma-1").header(HttpHeaders.IF_NONE_MATCH, etag))
                .andExpect(status().isNotModified()).andReturn();
        assertThat(notModified.getResponse().getContentAsByteArray()).isEmpty();
        assertThat(notModified.getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo(etag);

        when(jobs.findOpenText("gh-figma-1")).thenReturn(Optional.of("edited text"));
        mvc.perform(get("/api/jobs/gh-figma-1").header(HttpHeaders.IF_NONE_MATCH, etag)).andExpect(status().isOk());
    }

    @Test
    void aPostingsTextSharesTheRateLimitAndTheCorsRule() throws Exception {
        when(jobs.findOpenText("gh-figma-1")).thenReturn(Optional.of("text"));
        MockMvc mvc = mvc(controller(2));

        mvc.perform(get("/api/jobs").with(from("203.0.113.5"))).andExpect(status().isOk());
        mvc.perform(get("/api/jobs/gh-figma-1").with(from("203.0.113.5"))).andExpect(status().isOk());
        MvcResult limited = mvc.perform(get("/api/jobs/gh-figma-1").with(from("203.0.113.5")))
                .andExpect(status().isTooManyRequests()).andReturn();
        assertThat(Long.parseLong(limited.getResponse().getHeader(HttpHeaders.RETRY_AFTER))).isPositive();

        MockMvc open = mvc(controller(30));
        open.perform(get("/api/jobs/gh-figma-1").header(HttpHeaders.ORIGIN, ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGIN));
        open.perform(get("/api/jobs/gh-figma-1").header(HttpHeaders.ORIGIN, "https://evil.example"))
                .andExpect(status().isForbidden());
        open.perform(post("/api/jobs/gh-figma-1")).andExpect(status().isMethodNotAllowed());
    }

    // ---- helpers -----------------------------------------------------------------------------

    private JobApiController controller(int burst) {
        return new JobApiController(jobs, statusRepository(), properties(burst, false), clock);
    }

    private static ApiProperties properties(int burst, boolean trustForwarded) {
        return properties(burst, trustForwarded, "", "");
    }

    private static ApiProperties properties(int burst, boolean trustForwarded, String addressHeader,
            String secret) {
        // 60 a minute: one token a second.
        return new ApiProperties(ORIGIN, trustForwarded, addressHeader, secret, Duration.ofMinutes(1),
                new RateLimit(burst, 60));
    }

    private CrawlStatusRepository statusRepository() {
        return new CrawlStatusRepository() {
            @Override
            public void save(CrawlStatus saved) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<CrawlStatus> find() {
                if (storeFailure != null) {
                    throw storeFailure;
                }
                return status;
            }
        };
    }

    private void open(Job... open) {
        doAnswer(invocation -> {
            jobReads.incrementAndGet();
            if (storeFailure != null) {
                throw storeFailure;
            }
            return List.of(open);
        }).when(jobs).findAllOpen();
    }

    private static MockMvc mvc(JobApiController controller) {
        return MockMvcBuilders.standaloneSetup(controller).addPlaceholderValue("seekfolio.api.cors-origin", ORIGIN).build();
    }

    private static JsonNode fetch(JobApiController controller) throws Exception {
        return JSON.readTree(raw(controller));
    }

    private static String raw(JobApiController controller) throws Exception {
        MvcResult result = mvc(controller).perform(get("/api/jobs")).andExpect(status().isOk()).andReturn();
        return new String(result.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static RequestPostProcessor from(String address) {
        return (MockHttpServletRequest request) -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    /** What the sign-in filter does for a signed-in request: leave the user's id for the modules below it. */
    private static RequestPostProcessor signedInAs(String userId) {
        return (MockHttpServletRequest request) -> {
            request.setAttribute(SignedInUser.ID_ATTRIBUTE, userId);
            return request;
        };
    }

    private static TreeSet<String> names(JsonNode node) {
        TreeSet<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static Job jobWithText(String id, String text) {
        return Job.of(id, "greenhouse:a", id, "A", "Product Designer", "Remote", "Remote", false, "US", List.of("US"),
                List.of(), POSTED, PostedPrecision.TIMESTAMP, "https://boards.greenhouse.io/x/jobs/1", text, null, null,
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-19T22:14:00Z"), null);
    }

    private static Job job(String id, String source, String company, Instant postedAt, PostedPrecision precision, Salary salary) {
        return Job.of(id, source, id, company, "Product Designer", "San Francisco, CA", "Hybrid", false, "US",
                List.of("CA", "US"), List.of(new Place("US", "California", "San Francisco"), new Place("CA", null, null)),
                postedAt, precision, "https://boards.greenhouse.io/x/jobs/1", "plain text", salary, null,
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-19T22:14:00Z"), null);
    }

    /** A clock the test moves by hand. */
    private static final class TestClock extends Clock {
        private Instant now;

        TestClock(Instant now) {
            this.now = now;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
