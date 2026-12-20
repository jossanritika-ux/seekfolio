package design.seekfolio.ingest.adapters;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.BoardResult;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.ingest.SourceUnavailableException;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LeverAdapterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String URL = "https://api.lever.co/v0/postings/acme?mode=json";
    private static final Board ACME = new Board("lever", "acme", "Acme");
    private static final long OLD = 1_600_000_000_000L;
    private static final long NOW = RawFixtures.NOW.toEpochMilli();
    private static final long DAY = 86_400_000L;

    private static String job(String id, String title, String url, Long created, String extra) {
        return "{\"id\":" + quote(id) + ",\"text\":" + quote(title) + ",\"hostedUrl\":" + quote(url)
                + ",\"createdAt\":" + created + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    private static String design(String id) {
        return job(id, "Product Designer", "https://jobs.example/" + id, OLD, "");
    }

    private static String quote(String s) {
        return s == null ? "null" : "\"" + s + "\"";
    }

    private static String board(String... jobs) {
        return "[" + String.join(",", jobs) + "]";
    }

    private static BoardResult fetch(StubHttp http) {
        return new LeverAdapter(http, RawFixtures.CLOCK).fetch(ACME, RawFixtures.NOTHING_KNOWN);
    }

    @Test
    void parsesBoardIntoRawPostings() {
        StubHttp http = StubHttp.fixtures();
        Board palantir = RawFixtures.board("lever-palantir");
        BoardResult result = new LeverAdapter(http, RawFixtures.CLOCK).fetch(palantir, RawFixtures.NOTHING_KNOWN);

        assertThat(result.postings()).hasSize(5);
        assertThat(result.unchangedSourceJobIds()).isEmpty();
        RawPosting first = result.postings().get(0);
        assertThat(first.source()).isEqualTo("lever:palantir");
        assertThat(first.sourceJobId()).isEqualTo("2d8b7eaa-5c08-44ef-a0f0-5a96cee2794d");
        assertThat(first.company()).isEqualTo("palantir");
        assertThat(first.title()).isEqualTo("Product Designer");
        assertThat(first.location()).isEqualTo("London, United Kingdom");
        assertThat(first.workplace()).isEqualTo("hybrid");
        assertThat(first.postedRaw()).isEqualTo("1359590400000");
        assertThat(first.url()).startsWith("https://jobs.lever.co/palantir/");
        assertThat(first.country()).isEqualTo("GB");
        assertThat(first.descriptionPlain()).startsWith("A World-Changing Company");
        assertThat(first.descriptionHtml()).isNull();
        assertThat(first.sourceUpdatedAt()).isNull();
        assertThat(http.requests()).containsExactly("https://api.lever.co/v0/postings/palantir?mode=json");
    }

    @Test
    void buildsIdInLegacyFormat() {
        assertThat(RawFixtures.fetch("lever-palantir").postings().get(0).id())
                .isEqualTo("lv-palantir-2d8b7eaa-5c08-44ef-a0f0-5a96cee2794d");
    }

    @Test
    void skipsPostingWithNullTitle() {
        StubHttp http = StubHttp.empty().serve(URL, board(job("a", null, "https://j/a", NOW - 1000, ""), design("b")));
        assertThat(fetch(http).postings()).extracting(RawPosting::sourceJobId).containsExactly("b");
    }

    @Test
    void skipsPostingWithBlankTitle() {
        StubHttp http = StubHttp.empty().serve(URL, board(job("a", "   ", "https://j/a", NOW - 1000, "")));
        assertThat(fetch(http).postings()).isEmpty();
    }

    @Test
    void skipsPostingWithNullUrlWithoutFailingTheBatch() {
        StubHttp http = StubHttp.empty().serve(URL, board(job("a", "Product Designer", null, OLD, ""), design("b")));
        assertThat(fetch(http).postings()).extracting(RawPosting::sourceJobId).containsExactly("b");
        assertThat(RawFixtures.fetch("lever-edge-null-url").postings()).isEmpty();
    }

    @Test
    void skipsPostingWithBlankUrl() {
        StubHttp http = StubHttp.empty().serve(URL, board(job("a", "Product Designer", "  ", OLD, "")));
        assertThat(fetch(http).postings()).isEmpty();
    }

    @Test
    void keepsAPostingWhoseUrlIsNotHttps() {
        StubHttp http = StubHttp.empty().serve(URL, board(job("a", "Product Designer", "http://j/a", OLD, "")));
        assertThat(fetch(http).postings()).extracting(RawPosting::url).containsExactly("http://j/a");
    }

    @Test
    void readsDesignRolesAndFreshOthers() {
        StubHttp http = StubHttp.empty().serve(URL, board(
                job("d1", "Product Designer", "https://j/1", OLD, ""),
                job("d2", "Design Engineer", "https://j/2", OLD, ""),
                job("f1", "Account Executive", "https://j/3", NOW - 1000, ""),
                job("f2", "Account Executive", "https://j/4", NOW - DAY, ""),
                job("f3", "Account Executive", "https://j/5", NOW - DAY - 1, ""),
                job("f4", "Account Executive", "https://j/6", NOW + 1, ""),
                job("o1", "Account Executive", "https://j/7", OLD, ""),
                job("n1", "Account Executive", "https://j/8", null, "")));
        assertThat(fetch(http).postings()).extracting(RawPosting::sourceJobId).containsExactly("d1", "f1", "f2");
    }

    @Test
    void aHostileIdIsSkippedAndTheRestOfTheBoardStillWorks() {
        StubHttp http = StubHttp.empty().serve(URL, board(
                job("../../x", "Product Designer", "https://j/1", OLD, ""),
                job("https://evil.example/a", "Product Designer", "https://j/2", OLD, ""),
                job(null, "Product Designer", "https://j/3", OLD, ""),
                design("ok-1")));
        assertThat(fetch(http).postings()).extracting(RawPosting::id).containsExactly("lv-acme-ok-1");
        assertThat(http.requests()).containsExactly(URL);
    }

    @Test
    void neverRequestsAUrlThePayloadSupplies() {
        StubHttp http = StubHttp.empty().serve(URL, board(
                job("a", "Product Designer", "https://evil.example/follow", OLD,
                        "\"applyUrl\":\"https://evil.example/apply\",\"lists\":[{\"text\":\"t\",\"content\":\"<img src='https://evil.example/p.png'>\"}]")));
        fetch(http);
        assertThat(http.requests()).containsExactly(URL);
    }

    @Test
    void anIdThatIsNotAStringOrWholeNumberIsSkippedAndNoDetailIsReportedFailed() {
        String bad = "{\"id\":%s,\"text\":\"Product Designer\",\"hostedUrl\":\"https://j/x\",\"createdAt\":1600000000000}";
        StubHttp http = StubHttp.empty().serve(URL, board(bad.formatted("true"), bad.formatted("1.5"), bad.formatted("{}"), bad.formatted("7")));
        BoardResult result = fetch(http);
        assertThat(result.postings()).extracting(RawPosting::sourceJobId).containsExactly("7");
        assertThat(result.failedSourceJobIds()).isEmpty();
    }

    @Test
    void aFailingBoardCallThrowsWithOnlyHostAndStatus() {
        StubHttp http = StubHttp.empty().fail(URL, 502);
        assertThatThrownBy(() -> fetch(http)).isInstanceOf(SourceUnavailableException.class)
                .hasMessage("api.lever.co answered 502").hasMessageNotContaining("acme").hasNoCause();
    }

    @Test
    void aClientFailureThatLeaksContentIsReportedWithoutIt() {
        StubHttp http = StubHttp.empty().crash(URL, new IllegalStateException("SECRET-BODY"));
        assertThatThrownBy(() -> fetch(http)).isInstanceOf(SourceUnavailableException.class)
                .hasMessage("api.lever.co did not answer").hasNoCause();
    }

    @Test
    void anUnreadableOrWrongShapedBoardThrowsWithoutTheBody() {
        for (String body : List.of("SECRET-BODY", "{\"postings\":\"SECRET-BODY\"}", "")) {
            StubHttp http = StubHttp.empty().serve(URL, body);
            assertThatThrownBy(() -> fetch(http)).as(body).isInstanceOf(SourceUnavailableException.class)
                    .hasMessage("api.lever.co sent an unreadable body");
        }
    }

    @Test
    void plainTextIsComposedTheWayLiveJsComposesIt() {
        String extra = "\"descriptionPlain\":\"Intro\\n\\n\\nline\","
                + "\"lists\":[{\"text\":\"Responsibilities\",\"content\":\"<li>Design</li><li>Ship</li>\"},{\"content\":\"<p>No title</p>\"}],"
                + "\"additionalPlain\":\"Closing\"";
        RawPosting p = fetch(StubHttp.empty().serve(URL, board(job("a", "Product Designer", "https://j/a", OLD, extra))))
                .postings().get(0);
        assertThat(p.descriptionPlain()).isEqualTo(
                "Intro\n\n\nline\n\nResponsibilities\n• Design\n• Ship\n\nundefined\nNo title\n\nClosing");
    }

    @Test
    void emptyPartsAreLeftOutOfThePlainText() {
        RawPosting p = fetch(StubHttp.empty().serve(URL, board(job("a", "Product Designer", "https://j/a", OLD,
                "\"descriptionPlain\":\"\",\"additionalPlain\":\"Only this\""))))
                .postings().get(0);
        assertThat(p.descriptionPlain()).isEqualTo("Only this");
    }

    @Test
    void aDesignPostingWithoutACreatedTimeIsKeptWithNoPostedTime() {
        RawPosting p = fetch(StubHttp.empty().serve(URL, board(job("a", "Product Designer", "https://j/a", null, "")))).postings().get(0);
        assertThat(p.postedRaw()).isNull();
    }

    @Test
    void workplaceUnspecifiedIsEmptyAndLocationDefaultsToEmpty() {
        RawPosting p = fetch(StubHttp.empty().serve(URL, board(job("a", "Product Designer", "https://j/a", OLD,
                "\"workplaceType\":\"unspecified\"")))).postings().get(0);
        assertThat(p.workplace()).isEmpty();
        assertThat(p.location()).isEmpty();
    }

    @Test
    void structuredSalaryHonoursCurrencyAndInterval() {
        assertThat(salaryOf("USD", "per-year-salary", 120000, 150000))
                .isEqualTo(Salary.of(120_000, 150_000, "USD", PayPeriod.YEAR));
        assertThat(salaryOf("GBP", "per-year-salary", 90000, 110000))
                .isEqualTo(Salary.of(90_000, 110_000, "GBP", PayPeriod.YEAR));
        assertThat(salaryOf("USD", "per-hour", 45, 60)).isEqualTo(Salary.of(45, 60, "USD", PayPeriod.HOUR));
        assertThat(salaryOf("USD", "per-week-salary", 1000, 2000)).isNull();   // an interval nobody has verified
        assertThat(salaryOf("ZZZ", "per-year-salary", 120000, 150000)).isNull();
    }

    @Test
    void aSalaryRangeWithoutBothEndsIsIgnored() {
        for (String range : List.of("{\"min\":120000,\"currency\":\"USD\",\"interval\":\"per-year-salary\"}",
                "{\"min\":\"120000\",\"max\":\"150000\",\"currency\":\"USD\",\"interval\":\"per-year-salary\"}", "\"cheap\"", "null")) {
            RawPosting p = fetch(StubHttp.empty().serve(URL, board(job("a", "Product Designer", "https://j/a", OLD,
                    "\"salaryRange\":" + range)))).postings().get(0);
            assertThat(p.statedSalary()).as(range).isNull();
        }
    }

    private static Salary salaryOf(String currency, String interval, int min, int max) {
        String range = "{\"min\":" + min + ",\"max\":" + max + ",\"currency\":\"" + currency + "\",\"interval\":\"" + interval + "\"}";
        return fetch(StubHttp.empty().serve(URL, board(job("a", "Product Designer", "https://j/a", OLD, "\"salaryRange\":" + range))))
                .postings().get(0).statedSalary();
    }

    @Test
    void theCountryIsPassedThroughFromTheStructuredField() {
        RawPosting p = fetch(StubHttp.empty().serve(URL, board(job("a", "Product Designer", "https://j/a", OLD,
                "\"country\":\"de\"")))).postings().get(0);
        assertThat(p.country()).isEqualTo("de");   // validated and upper-cased by the Normalizer, not here
    }

    @Test
    void rawPayloadIsValidJsonOfThePostingObject() throws Exception {
        RawPosting p = RawFixtures.fetch("lever-palantir").postings().get(0);
        JsonNode raw = JSON.readTree(p.rawPayload());
        assertThat(raw.get("id").asText()).isEqualTo("2d8b7eaa-5c08-44ef-a0f0-5a96cee2794d");
        assertThat(raw.get("createdAt").asLong()).isEqualTo(1359590400000L);
        assertThat(raw.get("descriptionPlain").asText()).isEqualTo(JSON.readTree(
                java.nio.file.Files.readString(java.nio.file.Path.of("src/test/resources/fixtures/raw/lever-palantir.json")))
                .get(0).get("descriptionPlain").asText());
    }

    @Test
    void anOversizedRawPayloadIsStoredAsEmptyNotTruncated() {
        String big = "x".repeat(RawPosting.MAX_RAW_PAYLOAD);
        RawPosting p = fetch(StubHttp.empty().serve(URL,
                board(job("a", "Product Designer", "https://j/a", OLD, "\"descriptionPlain\":\"" + big + "\"")))).postings().get(0);
        assertThat(p.rawPayload()).isEmpty();
        assertThat(p.title()).isEqualTo("Product Designer");
    }

    @Test
    void aPayloadJustUnderTheCapIsKept() {
        String shell = job("a", "Product Designer", "https://j/a", OLD, "\"x\":\"@\"");
        String padded = shell.replace("@", "x".repeat(1 + RawPosting.MAX_RAW_PAYLOAD - shell.length()));
        assertThat(fetch(StubHttp.empty().serve(URL, board(padded))).postings().get(0).rawPayload())
                .hasSize(RawPosting.MAX_RAW_PAYLOAD);
    }

    @Test
    void refusesABoardOfAnotherProviderAndReportsItsOwn() {
        LeverAdapter adapter = new LeverAdapter(StubHttp.empty(), RawFixtures.CLOCK);
        assertThat(adapter.provider()).isEqualTo("lever");
        assertThatThrownBy(() -> adapter.fetch(new Board("ashby", "acme", "Acme"), RawFixtures.NOTHING_KNOWN))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
