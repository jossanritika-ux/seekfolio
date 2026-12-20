package design.seekfolio.ingest.adapters;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.BoardResult;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.ingest.SourceUnavailableException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AshbyAdapterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String URL = "https://api.ashbyhq.com/posting-api/job-board/acme";
    private static final Board ACME = new Board("ashby", "acme", "Acme");
    private static final String OLD = "2026-01-01T00:00:00Z";

    private static String job(String id, String title, String url, String published, String extra) {
        return "{\"id\":" + quote(id) + ",\"title\":" + quote(title) + ",\"jobUrl\":" + quote(url)
                + ",\"publishedAt\":" + quote(published) + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    private static String design(String id) {
        return job(id, "Product Designer", "https://jobs.example/" + id, OLD, "");
    }

    private static String quote(String s) {
        return s == null ? "null" : "\"" + s + "\"";
    }

    private static String board(String... jobs) {
        return "{\"jobs\":[" + String.join(",", jobs) + "]}";
    }

    private static BoardResult fetch(StubHttp http) {
        return new AshbyAdapter(http, RawFixtures.CLOCK).fetch(ACME, RawFixtures.NOTHING_KNOWN);
    }

    @Test
    void theListIsRequestedUnderTheListCapAndItsSizeIsReported() {
        String doc = board(design("a"));
        StubHttp http = StubHttp.empty().serve(URL, doc);

        BoardResult result = fetch(http);

        assertThat(http.kinds()).containsEntry(URL, PoliteHttpClient.ResponseKind.LIST);
        assertThat(result.listBytes()).isEqualTo(doc.getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void parsesBoardIntoRawPostings() {
        StubHttp http = StubHttp.fixtures();
        Board linear = RawFixtures.board("ashby-linear");
        BoardResult result = new AshbyAdapter(http, RawFixtures.CLOCK).fetch(linear, RawFixtures.NOTHING_KNOWN);

        assertThat(result.postings()).hasSize(5);
        assertThat(result.unchangedSourceJobIds()).isEmpty();
        RawPosting fourth = result.postings().get(3);
        assertThat(fourth.source()).isEqualTo("ashby:linear");
        assertThat(fourth.sourceJobId()).isEqualTo("b32de590-06ce-47d4-8994-66b936df908d");
        assertThat(fourth.company()).isEqualTo("Linear");
        assertThat(fourth.title()).isEqualTo("Production Designer");
        assertThat(fourth.location()).isEqualTo("North America; Europe");
        assertThat(fourth.workplace()).isEqualTo("Remote");
        assertThat(fourth.postedRaw()).isEqualTo("2026-08-06T19:59:03.067+00:00");
        assertThat(fourth.url()).startsWith("https://jobs.ashbyhq.com/linear/");
        assertThat(fourth.country()).isEqualTo("US");
        assertThat(fourth.sourceUpdatedAt()).isNull();
        assertThat(fourth.descriptionPlain()).isNotBlank();
        assertThat(fourth.descriptionHtml()).startsWith("<");
        assertThat(http.requests()).containsExactly("https://api.ashbyhq.com/posting-api/job-board/linear");
        // A region is not a country.
        assertThat(result.postings().get(2).country()).isNull();
    }

    @Test
    void buildsIdInLegacyFormat() {
        assertThat(RawFixtures.fetch("ashby-linear").postings().get(0).id())
                .isEqualTo("as-linear-a264869e-f058-487c-ab7f-9b77dffa427c");
    }

    @Test
    void skipsPostingWithNullTitle() {
        StubHttp http = StubHttp.empty().serve(URL, board(job("a", null, "https://j/a", "2026-12-19T11:00:00Z", ""), design("b")));
        assertThat(fetch(http).postings()).extracting(RawPosting::sourceJobId).containsExactly("b");
    }

    @Test
    void skipsPostingWithBlankTitle() {
        StubHttp http = StubHttp.empty().serve(URL, board(job("a", "   ", "https://j/a", "2026-12-19T11:00:00Z", "")));
        assertThat(fetch(http).postings()).isEmpty();
    }

    @Test
    void skipsPostingWithNullUrlWithoutFailingTheBatch() {
        StubHttp http = StubHttp.empty().serve(URL, board(job("a", "Product Designer", null, OLD, ""), design("b")));
        assertThat(fetch(http).postings()).extracting(RawPosting::sourceJobId).containsExactly("b");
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
    void readsDesignRolesAndFreshOthersButNotUnlistedOrOldOnes() {
        String fresh = "2026-12-19T11:00:00Z";
        StubHttp http = StubHttp.empty().serve(URL, board(
                job("d1", "Product Designer", "https://j/1", OLD, ""),
                job("d2", "Design Engineer", "https://j/2", OLD, ""),                         // design word but an engineer
                job("f1", "Account Executive", "https://j/3", fresh, ""),                      // fresh, not design
                job("f2", "Account Executive", "https://j/4", "2026-12-18T12:00:00Z", ""),     // exactly 24h
                job("f3", "Account Executive", "https://j/5", "2026-12-18T11:59:59.999Z", ""), // 1ms too old
                job("f4", "Account Executive", "https://j/6", "2026-12-19T12:00:00.001Z", ""), // future
                job("o1", "Account Executive", "https://j/7", OLD, ""),
                job("u1", "Product Designer", "https://j/8", OLD, "\"isListed\":false"),
                job("u2", "Product Designer", "https://j/9", OLD, "\"isListed\":\"false\""),
                job("l1", "Brand Designer", "https://j/10", OLD, "\"isListed\":true")));
        assertThat(fetch(http).postings()).extracting(RawPosting::sourceJobId)
                .containsExactly("d1", "f1", "f2", "u2", "l1");
    }

    @Test
    void aHostileIdIsSkippedAndTheRestOfTheBoardStillWorks() {
        StubHttp http = StubHttp.empty().serve(URL, board(
                job("../../x", "Product Designer", "https://j/1", OLD, ""),
                job("https://evil.example/a", "Product Designer", "https://j/2", OLD, ""),
                job(null, "Product Designer", "https://j/3", OLD, ""),
                design("ok-1")));
        assertThat(fetch(http).postings()).extracting(RawPosting::id).containsExactly("as-acme-ok-1");
        assertThat(http.requests()).containsExactly(URL);
    }

    @Test
    void neverRequestsAUrlThePayloadSupplies() {
        StubHttp http = StubHttp.empty().serve(URL, board(
                job("a", "Product Designer", "https://evil.example/follow", OLD,
                        "\"applyUrl\":\"https://evil.example/apply\",\"descriptionHtml\":\"<img src='https://evil.example/p.png'>\"")));
        fetch(http);
        assertThat(http.requests()).containsExactly(URL);
    }

    @Test
    void anIdThatIsNotAStringOrWholeNumberIsSkippedAndNoDetailIsReportedFailed() {
        String bad = "{\"id\":%s,\"title\":\"Product Designer\",\"jobUrl\":\"https://j/x\",\"publishedAt\":\"" + OLD + "\"}";
        StubHttp http = StubHttp.empty().serve(URL, board(bad.formatted("true"), bad.formatted("1.5"), bad.formatted("{}"), bad.formatted("7")));
        BoardResult result = fetch(http);
        assertThat(result.postings()).extracting(RawPosting::sourceJobId).containsExactly("7");
        assertThat(result.failedSourceJobIds()).isEmpty();
    }

    @Test
    void aFailingBoardCallThrowsWithOnlyHostAndStatus() {
        StubHttp http = StubHttp.empty().fail(URL, 500);
        assertThatThrownBy(() -> fetch(http)).isInstanceOf(SourceUnavailableException.class)
                .hasMessage("api.ashbyhq.com answered 500").hasMessageNotContaining("acme").hasNoCause();
    }

    @Test
    void aClientFailureThatLeaksContentIsReportedWithoutIt() {
        StubHttp http = StubHttp.empty().crash(URL, new IllegalStateException("SECRET-BODY"));
        assertThatThrownBy(() -> fetch(http)).isInstanceOf(SourceUnavailableException.class)
                .hasMessage("api.ashbyhq.com did not answer").hasNoCause();
    }

    @Test
    void anUnreadableOrWrongShapedBoardThrowsWithoutTheBody() {
        for (String body : List.of("SECRET-BODY", "{\"jobs\":{\"x\":\"SECRET-BODY\"}}", "{}")) {
            StubHttp http = StubHttp.empty().serve(URL, body);
            assertThatThrownBy(() -> fetch(http)).as(body).isInstanceOf(SourceUnavailableException.class)
                    .hasMessage("api.ashbyhq.com sent an unreadable body");
        }
    }

    @Test
    void fieldsAreMappedTheWayLiveJsMapsThem() {
        String extra = "\"location\":\"Seattle\",\"secondaryLocations\":[{\"location\":\"London\"},{\"location\":null},{}],"
                + "\"isRemote\":true,\"descriptionPlain\":\"plain\\n\\n\\ntext\",\"descriptionHtml\":\"<p>html</p>\","
                + "\"updatedAt\":\"2026-12-01T10:00:00-05:00\",\"address\":{\"postalAddress\":{\"addressCountry\":\"Germany\"}}";
        RawPosting p = fetch(StubHttp.empty().serve(URL, board(job("a", "Product Designer", "https://j/a", OLD, extra))))
                .postings().get(0);
        assertThat(p.location()).isEqualTo("Seattle; London");
        assertThat(p.workplace()).isEqualTo("Remote");            // isRemote with no workplaceType
        assertThat(p.descriptionPlain()).isEqualTo("plain\n\n\ntext");
        assertThat(p.descriptionHtml()).isEqualTo("<p>html</p>");
        assertThat(p.sourceUpdatedAt()).isEqualTo(Instant.parse("2026-12-01T15:00:00Z"));
        assertThat(p.country()).isEqualTo("DE");
        assertThat(p.statedSalary()).isNull();
    }

    @Test
    void aStatedWorkplaceTypeWinsOverIsRemote() {
        String extra = "\"workplaceType\":\"Hybrid\",\"isRemote\":true";
        RawPosting p = fetch(StubHttp.empty().serve(URL, board(job("a", "Product Designer", "https://j/a", OLD, extra))))
                .postings().get(0);
        assertThat(p.workplace()).isEqualTo("Hybrid");
    }

    @Test
    void rawPayloadIsValidJsonOfThePostingObject() throws Exception {
        RawPosting p = RawFixtures.fetch("ashby-linear").postings().get(0);
        JsonNode raw = JSON.readTree(p.rawPayload());
        assertThat(raw.get("id").asText()).isEqualTo("a264869e-f058-487c-ab7f-9b77dffa427c");
        assertThat(raw.get("descriptionPlain").asText()).isEqualTo(p.descriptionPlain());
        assertThat(raw.at("/address/postalAddress/addressCountry").asText()).isEqualTo("United States");
    }

    @Test
    void anOversizedRawPayloadIsStoredAsEmptyNotTruncated() {
        String big = "x".repeat(RawPosting.MAX_RAW_PAYLOAD);
        RawPosting p = fetch(StubHttp.empty().serve(URL,
                board(job("a", "Product Designer", "https://j/a", OLD, "\"descriptionPlain\":\"" + big + "\"")))).postings().get(0);
        assertThat(p.rawPayload()).isEmpty();
        assertThat(p.descriptionPlain()).hasSize(RawPosting.MAX_RAW_PAYLOAD);
    }

    @Test
    void aPayloadJustUnderTheCapIsKept() {
        String shell = job("a", "Product Designer", "https://j/a", OLD, "\"x\":\"@\"");
        String padded = shell.replace("@", "x".repeat(1 + RawPosting.MAX_RAW_PAYLOAD - shell.length()));
        RawPosting p = fetch(StubHttp.empty().serve(URL, board(padded))).postings().get(0);
        assertThat(p.rawPayload()).hasSize(RawPosting.MAX_RAW_PAYLOAD);
    }

    @Test
    void refusesABoardOfAnotherProviderAndReportsItsOwn() {
        AshbyAdapter adapter = new AshbyAdapter(StubHttp.empty(), RawFixtures.CLOCK);
        assertThat(adapter.provider()).isEqualTo("ashby");
        assertThatThrownBy(() -> adapter.fetch(new Board("lever", "acme", "Acme"), RawFixtures.NOTHING_KNOWN))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
