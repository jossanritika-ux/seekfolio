package design.seekfolio.ingest.adapters;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.BoardResult;
import design.seekfolio.ingest.KnownPosting;
import design.seekfolio.ingest.KnownPostings;
import design.seekfolio.ingest.Normalizer;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.ingest.SourceUnavailableException;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.PostedPrecision;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkdayAdapterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Board SALESFORCE = new Board("workday", "salesforce", "Salesforce",
            new Board.Workday("salesforce.wd12", "salesforce", "External_Career_Site"));
    private static final String BASE = "https://salesforce.wd12.myworkdayjobs.com/wday/cxs/salesforce/External_Career_Site";
    private static final String LIST = BASE + "/jobs";

    private static BoardResult fetch(StubHttp http) {
        return new WorkdayAdapter(http).fetch(SALESFORCE, RawFixtures.NOTHING_KNOWN);
    }

    private static BoardResult fetch(StubHttp http, KnownPostings known) {
        return new WorkdayAdapter(http).fetch(SALESFORCE, known);
    }

    private static String entry(String title, String path) {
        return "{\"title\":" + quote(title) + ",\"externalPath\":" + quote(path) + "}";
    }

    private static String quote(String s) {
        return s == null ? "null" : "\"" + s + "\"";
    }

    private static String page(String... entries) {
        return "{\"total\":" + entries.length + ",\"jobPostings\":[" + String.join(",", entries) + "]}";
    }

    private static String detail(String reqId, String title, String url) {
        return "{\"jobPostingInfo\":{\"title\":" + quote(title) + ",\"jobDescription\":\"<p>Hi</p>\",\"location\":\"Seattle, WA\","
                + "\"additionalLocations\":[],\"startDate\":\"2026-12-15\",\"jobReqId\":" + quote(reqId)
                + ",\"externalUrl\":" + quote(url) + ",\"country\":{\"descriptor\":\"United States of America\"}}}";
    }

    private static String detailUrl(String path) {
        return BASE + path;
    }

    private static String ids(BoardResult r) {
        return r.postings().stream().map(RawPosting::id).toList().toString();
    }

    private static List<String> gets(StubHttp http) {
        return http.requests().stream().filter(u -> !u.equals(LIST)).toList();
    }

    @Test
    void listPostsUseTheListCapDetailsTheDetailCapAndTheLargestListPageIsReported() {
        String path = "/job/Seattle-WA/Product-Designer_R-1";
        String big = "{\"padding\":\"" + "x".repeat(500) + "\"," + page(entry("Product Designer", path)).substring(1);
        StubHttp http = StubHttp.empty()
                .servePost(LIST, body -> body.contains("product designer") ? big : page())
                .serve(detailUrl(path), detail("R-1", "Product Designer", "https://jobs.example/R-1"));

        BoardResult result = fetch(http);

        assertThat(result.postings()).hasSize(1);
        assertThat(http.kinds()).containsEntry(LIST, PoliteHttpClient.ResponseKind.LIST)
                .containsEntry(detailUrl(path), PoliteHttpClient.ResponseKind.DETAIL);
        assertThat(result.listBytes()).isEqualTo(big.getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void theProviderIsWorkday() {
        assertThat(new WorkdayAdapter(StubHttp.empty()).provider()).isEqualTo("workday");
    }

    @Test
    void readsABoardInTheLegacyIdFormat() {
        BoardResult r = fetch(StubHttp.fixtures());

        assertThat(r.postings()).extracting(RawPosting::id).containsExactly(
                "wd-salesforce-R-100001", "wd-salesforce-R-100002", "wd-salesforce-R-100005", "wd-salesforce-R-100003");
        assertThat(r.postings()).extracting(RawPosting::sourceJobId)
                .containsExactly("R-100001", "R-100002", "R-100005", "R-100003");
        assertThat(r.unchangedSourceJobIds()).isEmpty();
        assertThat(r.failedSourceJobIds()).isEmpty();
        RawPosting first = r.postings().get(0);
        assertThat(first.source()).isEqualTo("workday:salesforce");
        assertThat(first.company()).isEqualTo("Salesforce");
        assertThat(first.title()).isEqualTo("Senior Product Designer");
        assertThat(first.location()).isEqualTo("Seattle, WA; Remote - US");
        assertThat(first.workplace()).isEmpty();
        assertThat(first.postedRaw()).isEqualTo("2026-12-15");
        assertThat(first.url()).isEqualTo("https://salesforce.wd12.myworkdayjobs.com/en-US/External_Career_Site/job/R-100001");
        assertThat(first.descriptionHtml()).isEqualTo("<p>Senior Product Designer at Salesforce.</p><ul><li>Craft things</li></ul>");
        assertThat(first.descriptionPlain()).isNull();
        assertThat(first.country()).isNull();
        assertThat(first.statedSalary()).isNull();
        assertThat(first.sourceUpdatedAt()).isNull();
        assertThat(first.foreignHint()).isFalse();
    }

    @Test
    void theMechanicalDesignEngineerIsReadButNotKeptAndSalesDirectorIsNeverRequested() {
        StubHttp http = StubHttp.fixtures();
        BoardResult r = fetch(http);

        assertThat(ids(r)).doesNotContain("R-100004").doesNotContain("R-100006");
        assertThat(gets(http)).contains(detailUrl("/job/Chicago-IL/Mechanical-Design-Engineer_R-100004"))
                .noneMatch(u -> u.contains("Sales-Director"));
    }

    @Test
    void searchesRunInOrderWithTheDocumentedBodiesAndStopOnAShortPage() {
        StubHttp http = StubHttp.fixtures();
        fetch(http);

        assertThat(http.postBodies()).containsExactly(
                "{\"appliedFacets\":{},\"limit\":20,\"offset\":0,\"searchText\":\"product designer\"}",
                "{\"appliedFacets\":{},\"limit\":20,\"offset\":0,\"searchText\":\"software engineer\"}",
                "{\"appliedFacets\":{},\"limit\":20,\"offset\":0,\"searchText\":\"manager\"}");
    }

    @Test
    void aFullPageIsFollowedByTheNextOffsetOfTheDesignSearchOnly() {
        List<String> full = IntStream.range(0, 20).mapToObj(i -> entry("Designer " + i, "/job/x/Designer-" + i + "_R-" + i)).toList();
        StubHttp http = StubHttp.empty().servePost(LIST, body -> body.contains("\"offset\":20")
                ? page(entry("Last Designer", "/job/x/Last_R-99"))
                : body.contains("product designer") ? page(full.toArray(String[]::new)) : page());
        fetch(http);

        assertThat(http.postBodies()).hasSize(4);
        assertThat(http.postBodies().get(1)).contains("\"offset\":20").contains("product designer");
        assertThat(http.postBodies().get(2)).contains("software engineer");
        assertThat(http.postBodies().get(3)).contains("\"searchText\":\"manager\"");
    }

    @Test
    void eachSearchKeepsOnlyTitlesThatFitItsOwnPattern() {
        StubHttp http = StubHttp.empty().servePost(LIST, body -> {
            if (body.contains("product designer")) {
                return page(entry("Software Engineer", "/job/a/SE_R-1"), entry("DESIGNER", "/job/a/D_R-2"));
            }
            if (body.contains("software engineer")) {
                return page(entry("Product Designer", "/job/a/PD_R-3"), entry("Senior Software Developer", "/job/a/SD_R-4"),
                        entry("Software Engineering Lead", "/job/a/SEL_R-5"), entry("Software Tester", "/job/a/ST_R-6"));
            }
            return page(entry("Office Manager", "/job/a/OM_R-7"), entry("Managerial Assistant", "/job/a/MA_R-8"),
                    entry("Developer", "/job/a/DV_R-9"), entry(null, "/job/a/N_R-10"));
        });
        fetch(http);

        assertThat(gets(http)).containsExactly(detailUrl("/job/a/D_R-2"), detailUrl("/job/a/SD_R-4"),
                detailUrl("/job/a/SEL_R-5"), detailUrl("/job/a/OM_R-7"));
    }

    @Test
    void aPostingTheSearchesBothFindIsReadOnce() {
        StubHttp http = StubHttp.fixtures();
        fetch(http); // "Staff Design Manager" matches the design and the manager search

        assertThat(gets(http).stream().filter(u -> u.endsWith("_R-100002")).count()).isEqualTo(1);
        assertThat(gets(http)).hasSize(5);
    }

    @Test
    void aPostingKeptByFullTitleMustBeADesignSoftwareOrManagerRole() {
        StubHttp http = StubHttp.empty()
                .servePost(LIST, body -> body.contains("product designer")
                        ? page(entry("Designer A", "/job/a/A_R-1"), entry("Designer B", "/job/a/B_R-2"), entry("Designer C", "/job/a/C_R-3"),
                                entry("Designer D", "/job/a/D_R-4"), entry("Designer E", "/job/a/E_R-5"))
                        : page())
                .serve(detailUrl("/job/a/A_R-1"), detail("R-1", "Senior Software Developer", "https://x.example/1"))
                .serve(detailUrl("/job/a/B_R-2"), detail("R-2", "Engineering Manager", "https://x.example/2"))
                .serve(detailUrl("/job/a/C_R-3"), detail("R-3", "Chip Design Lead", "https://x.example/3"))
                .serve(detailUrl("/job/a/D_R-4"), detail("R-4", "Managerial Software Aide", "https://x.example/4"))
                .serve(detailUrl("/job/a/E_R-5"), detail("R-5", "Software Tester", "https://x.example/5"));

        assertThat(fetch(http).postings()).extracting(RawPosting::sourceJobId).containsExactly("R-1", "R-2");
    }

    @Test
    void anExternalPathThatCouldLeaveTheSiteIsNeverRequested() {
        List<String> hostile = List.of("https://evil.example/job/x_R-1", "//evil.example/job/x_R-2", "/job/../x_R-3",
                "/other/x_R-4", "/job/x_R-5?y=1", "/job/x_R-6#f", "/job/a//b_R-7", "/job/%2e%2e/x_R-8", "/job/%2F/x_R-9",
                "/job/" + "a".repeat(201), "job/x_R-10", "/job/x_R-11 y", "");
        List<String> entries = new ArrayList<>(hostile.stream().map(p -> entry("Designer", p)).toList());
        entries.add(entry("Designer", null));
        entries.add(entry("Designer", "/job/ok/Designer_R-12"));
        StubHttp http = StubHttp.empty()
                .servePost(LIST, body -> body.contains("product designer") ? page(entries.toArray(String[]::new)) : page())
                .serve(detailUrl("/job/ok/Designer_R-12"), detail("R-12", "Designer", "https://x.example/12"));

        BoardResult r = fetch(http);

        assertThat(gets(http)).containsExactly(detailUrl("/job/ok/Designer_R-12"));
        assertThat(r.postings()).extracting(RawPosting::sourceJobId).containsExactly("R-12");
        assertThat(r.failedSourceJobIds()).isEmpty();
    }

    @Test
    void aDeclaredCountryOutsideTheUnitedStatesIsAppendedToTheLocationAndHintsForeign() {
        RawPosting warsaw = fetch(StubHttp.fixtures()).postings().stream()
                .filter(p -> p.sourceJobId().equals("R-100005")).findFirst().orElseThrow();

        assertThat(warsaw.location()).isEqualTo("Warsaw; Poland");
        assertThat(warsaw.foreignHint()).isTrue();
        Job job = new Normalizer(RawFixtures.CLOCK).normalize(warsaw).orElseThrow();
        assertThat(job.foreignOnly()).isTrue();
    }

    @Test
    void aUnitedStatesCountryOrNoCountryAddsNothing() {
        String noCountry = "{\"jobPostingInfo\":{\"title\":\"Designer\",\"location\":\"Austin, TX\",\"additionalLocations\":[\"Remote\"],"
                + "\"jobReqId\":\"R-1\",\"externalUrl\":\"https://x.example/1\",\"startDate\":\"2026-12-15\"}}";
        StubHttp http = StubHttp.empty()
                .servePost(LIST, body -> body.contains("product designer") ? page(entry("Designer", "/job/a/D_R-1")) : page())
                .serve(detailUrl("/job/a/D_R-1"), noCountry);

        RawPosting p = fetch(http).postings().get(0);

        assertThat(p.location()).isEqualTo("Austin, TX; Remote");
        assertThat(p.foreignHint()).isFalse();
    }

    @Test
    void aDateOnlyStartDateNormalizesToDatePrecision() {
        RawPosting first = fetch(StubHttp.fixtures()).postings().get(0);

        Job job = new Normalizer(RawFixtures.CLOCK).normalize(first).orElseThrow();

        assertThat(job.postedPrecision()).isEqualTo(PostedPrecision.DATE);
        assertThat(job.id()).isEqualTo("wd-salesforce-R-100001");
        assertThat(job.sourceJobId()).isEqualTo("R-100001");
    }

    @Test
    void theIdKeepsLettersDigitsUnderscoreAndHyphenOnlyButTheSourceJobIdIsRaw() {
        StubHttp http = StubHttp.empty()
                .servePost(LIST, body -> body.contains("product designer") ? page(entry("Designer", "/job/a/D_R-1")) : page())
                .serve(detailUrl("/job/a/D_R-1"), detail("R 12/3_x-y.z", "Designer", "https://x.example/1"));

        RawPosting p = fetch(http).postings().get(0);

        assertThat(p.id()).isEqualTo("wd-salesforce-R123_x-yz");
        assertThat(p.sourceJobId()).isEqualTo("R 12/3_x-y.z");
    }

    @Test
    void aPostingWithoutARequisitionIdATitleOrALinkIsSkippedAndTheBoardGoesOn() {
        StubHttp http = StubHttp.empty()
                .servePost(LIST, body -> body.contains("product designer")
                        ? page(entry("Designer", "/job/a/A_R-1"), entry("Designer", "/job/a/B_R-2"), entry("Designer", "/job/a/C_R-3"),
                                entry("Designer", "/job/a/D_R-4"), entry("Designer", "/job/a/E_R-5"), entry("Designer", "/job/a/F_R-6"))
                        : page())
                .serve(detailUrl("/job/a/A_R-1"), detail("", "Designer", "https://x.example/1"))
                .serve(detailUrl("/job/a/B_R-2"), detail("  ", "Designer", "https://x.example/2"))
                .serve(detailUrl("/job/a/C_R-3"), detail("R-3", " ", "https://x.example/3"))
                .serve(detailUrl("/job/a/D_R-4"), detail("R-4", "Designer", ""))
                .serve(detailUrl("/job/a/E_R-5"), detail("###", "Designer", "https://x.example/5"))
                .serve(detailUrl("/job/a/F_R-6"), detail("R-6", "Designer", "https://x.example/6"));

        BoardResult r = fetch(http);

        assertThat(r.postings()).extracting(RawPosting::sourceJobId).containsExactly("R-6");
        assertThat(r.failedSourceJobIds()).isEmpty();
    }

    @Test
    void aPostingAlreadyStoredIsNotFetchedAgainAndIsReportedUnchanged() {
        StubHttp http = StubHttp.fixtures();
        List<String> asked = new ArrayList<>();
        KnownPostings known = id -> {
            asked.add(id);
            return id.equals("R-100001") ? Optional.of(new KnownPosting(null)) : Optional.empty();
        };

        BoardResult r = fetch(http, known);

        assertThat(r.unchangedSourceJobIds()).containsExactly("R-100001");
        assertThat(gets(http)).noneMatch(u -> u.endsWith("_R-100001"));
        assertThat(r.postings()).extracting(RawPosting::sourceJobId).containsExactly("R-100002", "R-100005", "R-100003");
        assertThat(asked).contains("R-100001", "R-100002");
    }

    @Test
    void theLookupKeyIsTheRequisitionIdAfterTheLastUnderscoreOfTheLastSegment() {
        assertThat(WorkdayAdapter.lookupKey("/job/Seattle-WA/Senior-Designer_R-123456")).contains("R-123456");
        assertThat(WorkdayAdapter.lookupKey("/job/A_B/Title_x_R-9")).contains("R-9");
        assertThat(WorkdayAdapter.lookupKey("/job/Seattle/NoKey")).isEmpty();
        assertThat(WorkdayAdapter.lookupKey("/job/Seattle/Trailing_")).isEmpty();
        assertThat(WorkdayAdapter.lookupKey("/job/Seattle/Odd_R.1")).isEmpty();
        assertThat(WorkdayAdapter.lookupKey("/job/Under_score/NoKey")).isEmpty();
    }

    @Test
    void aPathWithNoKeyIsAlwaysFetched() {
        StubHttp http = StubHttp.empty()
                .servePost(LIST, body -> body.contains("product designer") ? page(entry("Designer", "/job/a/NoKey")) : page())
                .serve(detailUrl("/job/a/NoKey"), detail("R-1", "Designer", "https://x.example/1"));

        BoardResult r = fetch(http, id -> Optional.of(new KnownPosting(null)));

        assertThat(r.postings()).hasSize(1);
        assertThat(r.unchangedSourceJobIds()).isEmpty();
    }

    @Test
    void oneFailingDetailIsReportedAndTheOthersAreStillRead() {
        StubHttp http = StubHttp.fixtures().fail(detailUrl("/job/San-Francisco-CA/Software-Engineer-Platform_R-100003"), 503);

        BoardResult r = fetch(http);

        assertThat(r.failedSourceJobIds()).containsExactly("R-100003");
        assertThat(r.postings()).extracting(RawPosting::sourceJobId).containsExactly("R-100001", "R-100002", "R-100005");
    }

    @Test
    void aDetailThatCrashesOrIsNotJsonIsAFailedPostingNotAFailedBoard() {
        StubHttp http = StubHttp.fixtures()
                .crash(detailUrl("/job/Seattle-WA/Senior-Product-Designer_R-100001"), new IllegalStateException("secret posting text"))
                .serve(detailUrl("/job/Remote-US/Staff-Design-Manager_R-100002"), "<html>nope</html>");

        BoardResult r = fetch(http);

        assertThat(r.failedSourceJobIds()).containsExactly("R-100001", "R-100002");
        assertThat(r.postings()).extracting(RawPosting::sourceJobId).containsExactly("R-100005", "R-100003");
    }

    @Test
    void aFailingListCallThrowsWithHostAndStatusOnly() {
        StubHttp http = StubHttp.fixtures().failPost(LIST, 502);

        assertThatThrownBy(() -> fetch(http)).isInstanceOf(SourceUnavailableException.class)
                .hasMessage("salesforce.wd12.myworkdayjobs.com answered 502");
    }

    @Test
    void aListThatCrashesOrIsNotJsonFailsTheBoardWithoutLeakingContent() {
        StubHttp crash = StubHttp.empty().servePost(LIST, body -> {
            throw new IllegalStateException("secret posting text");
        });
        assertThatThrownBy(() -> fetch(crash)).isInstanceOf(SourceUnavailableException.class)
                .hasMessageNotContaining("secret").hasMessageContaining("salesforce.wd12.myworkdayjobs.com");
        StubHttp junk = StubHttp.empty().servePost(LIST, body -> "<html>secret</html>");
        assertThatThrownBy(() -> fetch(junk)).isInstanceOf(SourceUnavailableException.class)
                .hasMessageNotContaining("secret");
    }

    @Test
    void aListFailureOnALaterSearchFailsTheBoard() {
        StubHttp http = StubHttp.fixtures().servePost(LIST, body -> {
            if (body.contains("manager")) {
                throw new SourceUnavailableException("salesforce.wd12.myworkdayjobs.com", 500);
            }
            return page();
        });

        assertThatThrownBy(() -> fetch(http)).isInstanceOf(SourceUnavailableException.class);
    }

    @Test
    void aListWithNoPostingsArrayIsAnEmptyPage() {
        StubHttp http = StubHttp.empty().servePost(LIST, body -> "{\"total\":0}");

        assertThat(fetch(http).postings()).isEmpty();
        assertThat(http.postBodies()).hasSize(3);
    }

    @Test
    void candidatesPerBoardAreCappedAt500() {
        String[] many = IntStream.range(0, 600).mapToObj(i -> entry("Designer", "/job/a/D-" + i + "_R-" + i)).toArray(String[]::new);
        StubHttp http = StubHttp.empty().servePost(LIST, body -> page(many));

        BoardResult r = fetch(http);

        assertThat(gets(http)).hasSize(WorkdayAdapter.MAX_CANDIDATES);
        assertThat(r.failedSourceJobIds()).hasSize(WorkdayAdapter.MAX_CANDIDATES);
    }

    @Test
    void theRawPayloadHoldsTheListEntryAndTheDetailAsJson() throws Exception {
        RawPosting first = fetch(StubHttp.fixtures()).postings().get(0);

        JsonNode raw = JSON.readTree(first.rawPayload());

        assertThat(raw.get("list").get("externalPath").asText()).isEqualTo("/job/Seattle-WA/Senior-Product-Designer_R-100001");
        assertThat(raw.get("detail").get("jobPostingInfo").get("jobReqId").asText()).isEqualTo("R-100001");
    }

    @Test
    void anOversizedRawPayloadIsStoredAsEmptyNotAsBrokenJson() {
        String huge = "x".repeat(RawPosting.MAX_RAW_PAYLOAD);
        String body = "{\"jobPostingInfo\":{\"title\":\"Designer\",\"jobDescription\":\"" + huge
                + "\",\"jobReqId\":\"R-1\",\"externalUrl\":\"https://x.example/1\"}}";
        StubHttp http = StubHttp.empty()
                .servePost(LIST, b -> b.contains("product designer") ? page(entry("Designer", "/job/a/D_R-1")) : page())
                .serve(detailUrl("/job/a/D_R-1"), body);

        assertThat(fetch(http).postings().get(0).rawPayload()).isEmpty();
    }

    @Test
    void refusesABoardOfAnotherProvider() {
        assertThatThrownBy(() -> new WorkdayAdapter(StubHttp.empty())
                .fetch(new Board("lever", "x", "X"), RawFixtures.NOTHING_KNOWN)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void everyRequestGoesToTheBoardsOwnWorkdaySite() {
        StubHttp http = StubHttp.fixtures();
        fetch(http);

        assertThat(http.requests()).allMatch(u -> u.startsWith(BASE + "/"));
    }
}
