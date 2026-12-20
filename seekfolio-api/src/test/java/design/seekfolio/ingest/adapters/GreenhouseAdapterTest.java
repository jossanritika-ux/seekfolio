package design.seekfolio.ingest.adapters;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.BoardResult;
import design.seekfolio.ingest.IngestProperties;
import design.seekfolio.ingest.JobFamilies;
import design.seekfolio.ingest.KnownPosting;
import design.seekfolio.ingest.KnownPostings;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.ingest.SourceUnavailableException;
import design.seekfolio.jobs.PayPeriod;
import design.seekfolio.jobs.Salary;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GreenhouseAdapterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROOT = "https://boards-api.greenhouse.io/v1/boards/acme/jobs";
    private static final Board ACME = new Board("greenhouse", "acme", "Acme");
    private static final String OLD = "2026-01-01T00:00:00Z";

    private static String entry(String id, String title, String firstPublished, String updatedAt) {
        return "{\"id\":" + id + ",\"title\":" + quote(title) + ",\"first_published\":" + quote(firstPublished)
                + ",\"updated_at\":" + quote(updatedAt) + "}";
    }

    private static String quote(String s) {
        return s == null ? "null" : "\"" + s + "\"";
    }

    private static String list(String... entries) {
        return "{\"jobs\":[" + String.join(",", entries) + "]}";
    }

    private static String detail(String id, String title, String url) {
        return "{\"id\":" + id + ",\"title\":" + quote(title) + ",\"absolute_url\":" + quote(url)
                + ",\"first_published\":\"" + OLD + "\",\"updated_at\":\"" + OLD + "\",\"location\":{\"name\":\"Remote\"},"
                + "\"content\":\"&lt;p&gt;Design things.&lt;/p&gt;\"}";
    }

    private static String detailUrl(String id) {
        return ROOT + "/" + id + "?pay_transparency=true";
    }

    private static BoardResult fetch(StubHttp http) {
        return new GreenhouseAdapter(http, RawFixtures.CLOCK).fetch(ACME, RawFixtures.NOTHING_KNOWN);
    }

    private static BoardResult fetch(StubHttp http, KnownPostings known) {
        return new GreenhouseAdapter(http, RawFixtures.CLOCK).fetch(ACME, known);
    }

    @Test
    void theListUsesTheListCapTheDetailsUseTheDetailCapAndOnlyTheListSizeIsReported() {
        String list = list(entry("1", "Product Designer", OLD, OLD));
        StubHttp http = StubHttp.empty().serve(ROOT, list).serve(detailUrl("1"), detail("1", "Product Designer", "https://j/1"));

        BoardResult result = fetch(http);

        assertThat(result.postings()).hasSize(1);
        assertThat(http.kinds()).containsEntry(ROOT, PoliteHttpClient.ResponseKind.LIST)
                .containsEntry(detailUrl("1"), PoliteHttpClient.ResponseKind.DETAIL);
        assertThat(result.listBytes()).isEqualTo(list.getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void parsesBoardIntoRawPostings() {
        StubHttp http = StubHttp.fixtures();
        Board figma = RawFixtures.board("greenhouse-figma");
        BoardResult result = new GreenhouseAdapter(http, RawFixtures.CLOCK).fetch(figma, RawFixtures.NOTHING_KNOWN);

        assertThat(result.board()).isEqualTo(figma);
        assertThat(result.unchangedSourceJobIds()).isEmpty();
        assertThat(result.postings()).hasSize(2);
        RawPosting second = result.postings().get(1);
        assertThat(second.source()).isEqualTo("greenhouse:figma");
        assertThat(second.sourceJobId()).isEqualTo("6201114004");
        assertThat(second.company()).isEqualTo("Figma");
        assertThat(second.title()).isEqualTo("Director, Product Design - AI & Context");
        assertThat(second.location()).isEqualTo("San Francisco, CA • New York, NY • United States");
        assertThat(second.postedRaw()).isEqualTo("2026-09-22T19:04:41-04:00");
        assertThat(second.url()).isEqualTo("https://boards.greenhouse.io/figma/jobs/6201114004?gh_jid=6201114004");
        assertThat(second.sourceUpdatedAt()).isEqualTo(Instant.parse("2026-10-27T17:40:12Z"));
        assertThat(second.statedSalary()).isEqualTo(Salary.of(290_000, 376_000, "USD", PayPeriod.YEAR));
        assertThat(second.descriptionHtml()).startsWith("<div class=\"content-intro\">");
        assertThat(second.country()).isNull();
        // The list, then one detail per posting, every URL built from the board token and the id.
        assertThat(http.requests()).containsExactly(
                "https://boards-api.greenhouse.io/v1/boards/figma/jobs",
                "https://boards-api.greenhouse.io/v1/boards/figma/jobs/6203089004?pay_transparency=true",
                "https://boards-api.greenhouse.io/v1/boards/figma/jobs/6201114004?pay_transparency=true");
    }

    @Test
    void buildsIdInLegacyFormat() {
        assertThat(RawFixtures.fetch("greenhouse-figma").postings()).extracting(RawPosting::id)
                .containsExactly("gh-figma-6203089004", "gh-figma-6201114004");
    }

    @Test
    void skipsPostingWithNullTitle() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, OLD), entry("2", "Brand Designer", OLD, OLD)))
                .serve(detailUrl("1"), detail("1", null, "https://x.example/1"))
                .serve(detailUrl("2"), detail("2", "Brand Designer", "https://x.example/2"));
        assertThat(fetch(http).postings()).extracting(RawPosting::sourceJobId).containsExactly("2");
    }

    @Test
    void skipsPostingWithBlankTitle() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, OLD)))
                .serve(detailUrl("1"), detail("1", "   ", "https://x.example/1"));
        assertThat(fetch(http).postings()).isEmpty();
    }

    @Test
    void skipsPostingWithNullUrlWithoutFailingTheBatch() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, OLD), entry("2", "Brand Designer", OLD, OLD)))
                .serve(detailUrl("1"), detail("1", "Product Designer", null))
                .serve(detailUrl("2"), detail("2", "Brand Designer", "https://x.example/2"));
        assertThat(fetch(http).postings()).extracting(RawPosting::sourceJobId).containsExactly("2");
    }

    @Test
    void skipsPostingWithBlankUrl() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, OLD)))
                .serve(detailUrl("1"), detail("1", "Product Designer", "  "));
        assertThat(fetch(http).postings()).isEmpty();
    }

    @Test
    void keepsAPostingWhoseUrlIsNotHttps() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, OLD)))
                .serve(detailUrl("1"), detail("1", "Product Designer", "http://x.example/1"));
        assertThat(fetch(http).postings()).extracting(RawPosting::url).containsExactly("http://x.example/1");
    }

    @Test
    void readsDesignRolesAndOnlyTheFirstFifteenFreshOthers() {
        List<String> entries = new ArrayList<>();
        entries.add(entry("1", "Software Engineer", "2026-12-19T11:00:00Z", OLD));        // fresh but not design
        for (int i = 0; i < 17; i++) {
            entries.add(entry(String.valueOf(100 + i), "Account Executive", "2026-12-19T10:00:00Z", OLD));
        }
        entries.add(entry("2", "Product Designer", OLD, OLD));                              // design, old
        entries.add(entry("3", "Design Engineer", "2026-12-19T11:00:00Z", OLD));           // excluded as design
        entries.add(entry("4", "Sales Lead", OLD, OLD));                                    // old and not design
        StubHttp http = StubHttp.empty().serve(ROOT, list(entries.toArray(String[]::new)));
        List<String> ids = new ArrayList<>(List.of("1", "2", "3", "4"));
        for (int i = 0; i < 17; i++) {
            ids.add(String.valueOf(100 + i));
        }
        ids.forEach(id -> http.serve(detailUrl(id), detail(id, "Product Designer", "https://x.example/" + id)));

        fetch(http);

        List<String> asked = http.requests().subList(1, http.requests().size());
        // Design first, then the first 15 fresh others in board order: 1, then 100..113.
        assertThat(asked).hasSize(1 + 15);
        assertThat(asked.get(0)).isEqualTo(detailUrl("2"));
        assertThat(asked.get(1)).isEqualTo(detailUrl("1"));
        assertThat(asked.get(15)).isEqualTo(detailUrl("113"));
        assertThat(asked).doesNotContain(detailUrl("114"), detailUrl("3"), detailUrl("4"));
    }

    @Test
    void withFamiliesAPostingIsReadForItsTitleAloneAndFreshnessBuysNothing() {
        JobFamilies families = new JobFamilies(new IngestProperties(List.of(ACME)));
        JobFamilies allFour = allFamilies();
        StubHttp http = StubHttp.empty().serve(ROOT, list(
                entry("1", "Account Executive", OLD, OLD),                       // old, sales: read
                entry("2", "Receptionist", "2026-12-19T11:00:00Z", OLD),         // fresh, in no family: not read
                entry("3", "Staff Software Engineer", OLD, OLD),
                entry("4", "Product Designer", OLD, OLD)));
        ids("1", "3", "4").forEach(id -> http.serve(detailUrl(id), detail(id, "Role", "https://x.example/" + id)));

        BoardResult result = new GreenhouseAdapter(http, RawFixtures.CLOCK, allFour).fetch(ACME, RawFixtures.NOTHING_KNOWN);

        assertThat(result.postings()).extracting(RawPosting::sourceJobId).containsExactly("1", "3", "4");
        assertThat(http.requests()).doesNotContain(detailUrl("2"));
        // The same board under design alone reads only the designer.
        StubHttp designOnly = StubHttp.empty().serve(ROOT, list(entry("1", "Account Executive", OLD, OLD),
                entry("4", "Product Designer", OLD, OLD))).serve(detailUrl("4"), detail("4", "Role", "https://x.example/4"));
        assertThat(new GreenhouseAdapter(designOnly, RawFixtures.CLOCK, families).fetch(ACME, RawFixtures.NOTHING_KNOWN)
                .postings()).extracting(RawPosting::sourceJobId).containsExactly("4");
    }

    private static JobFamilies allFamilies() {
        IngestProperties.Family tech = new IngestProperties.Family(true, List.of("engineer"), null);
        IngestProperties.Family sales = new IngestProperties.Family(true, List.of("account executive"), null);
        IngestProperties.Family design = new IngestProperties.Family(true, List.of("design"), null);
        return new JobFamilies(new IngestProperties(List.of(ACME), null, null, null, null, null,
                new IngestProperties.Families(design, tech, sales, null), false));
    }

    @Test
    void freshMeansWithinTwentyFourHoursAndNotInTheFuture() {
        StubHttp http = StubHttp.empty().serve(ROOT, list(
                entry("1", "Sales A", "2026-12-18T12:00:00Z", OLD),          // exactly 24h old: fresh
                entry("2", "Sales B", "2026-12-18T11:59:59.999Z", OLD),      // 1ms over: not
                entry("3", "Sales C", "2026-12-19T12:00:00Z", OLD),          // now: fresh
                entry("4", "Sales D", "2026-12-19T12:00:00.001Z", OLD),      // future: not
                entry("5", "Sales E", null, OLD)));                          // never published: not
        ids("1", "3").forEach(id -> http.serve(detailUrl(id), detail(id, "Sales", "https://x.example/" + id)));

        assertThat(fetch(http).postings()).extracting(RawPosting::sourceJobId).containsExactly("1", "3");
        assertThat(http.requests()).containsExactly(ROOT, detailUrl("1"), detailUrl("3"));
    }

    private static List<String> ids(String... ids) {
        return List.of(ids);
    }

    @Test
    void aHostileIdMakesNoRequestAndTheRestOfTheBoardStillWorks() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(
                        entry("\"../../secret\"", "Product Designer", OLD, OLD),
                        entry("\"https://evil.example/x\"", "Product Designer", OLD, OLD),
                        entry("\"1/../2\"", "Product Designer", OLD, OLD),
                        entry("\"" + "a".repeat(65) + "\"", "Product Designer", OLD, OLD),
                        entry("\"\"", "Product Designer", OLD, OLD),
                        entry("null", "Product Designer", OLD, OLD),
                        entry("42", "Product Designer", OLD, OLD)))
                .serve(detailUrl("42"), detail("42", "Product Designer", "https://x.example/42"));

        BoardResult result = fetch(http);

        assertThat(result.postings()).extracting(RawPosting::sourceJobId).containsExactly("42");
        assertThat(http.requests()).containsExactly(ROOT, detailUrl("42"));
    }

    @Test
    void neverRequestsAUrlThePayloadSupplies() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, OLD)))
                .serve(detailUrl("1"), detail("1", "Product Designer", "https://evil.example/follow-me"));
        fetch(http);
        assertThat(http.requests()).allSatisfy(u -> assertThat(u).startsWith("https://boards-api.greenhouse.io/v1/boards/acme/jobs"));
    }

    @Test
    void aFailingListCallThrowsWithOnlyHostAndStatus() {
        StubHttp http = StubHttp.empty().fail(ROOT, 503);
        assertThatThrownBy(() -> fetch(http)).isInstanceOf(SourceUnavailableException.class)
                .hasMessage("boards-api.greenhouse.io answered 503")
                .hasMessageNotContaining("acme").hasNoCause();
    }

    @Test
    void aListClientFailureThatLeaksContentIsReportedWithoutIt() {
        StubHttp http = StubHttp.empty().crash(ROOT, new IllegalStateException("SECRET-BODY from " + ROOT));
        assertThatThrownBy(() -> fetch(http)).isInstanceOf(SourceUnavailableException.class)
                .hasMessage("boards-api.greenhouse.io did not answer")
                .hasMessageNotContaining("SECRET").hasNoCause();
    }

    @Test
    void anUnreadableOrWrongShapedListThrowsWithoutTheBody() {
        for (String body : List.of("<html>SECRET-BODY", "{\"jobs\":\"SECRET-BODY\"}", "[]", "")) {
            StubHttp http = StubHttp.empty().serve(ROOT, body);
            assertThatThrownBy(() -> fetch(http)).as(body).isInstanceOf(SourceUnavailableException.class)
                    .hasMessage("boards-api.greenhouse.io sent an unreadable body");
        }
    }

    @Test
    void aNullListBodyThrowsAsUnreadable() {
        StubHttp http = StubHttp.empty().serve(ROOT, null);
        assertThatThrownBy(() -> fetch(http)).isInstanceOf(SourceUnavailableException.class)
                .hasMessage("boards-api.greenhouse.io sent an unreadable body");
    }

    @Test
    void aFailingDetailCallSkipsThatPostingOnly() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, OLD), entry("2", "Brand Designer", OLD, OLD),
                        entry("3", "Logo Designer", OLD, OLD)))
                .fail(detailUrl("1"), 404)
                .crash(detailUrl("2"), new IllegalStateException("boom"))
                .serve(detailUrl("3"), detail("3", "Logo Designer", "https://x.example/3"));
        BoardResult result = fetch(http);
        assertThat(result.postings()).extracting(RawPosting::sourceJobId).containsExactly("3");
        assertThat(result.failedSourceJobIds()).containsExactly("1", "2");
        assertThat(result.unchangedSourceJobIds()).isEmpty();
    }

    @Test
    void whenEveryDetailCallFailsTheBoardStillReturnsWithAllIdsReportedFailed() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, OLD), entry("2", "Brand Designer", OLD, OLD)));
        BoardResult result = fetch(http);   // no detail is served: both answer 404
        assertThat(result.postings()).isEmpty();
        assertThat(result.failedSourceJobIds()).containsExactly("1", "2");
    }

    @Test
    void aPostingSkippedForNoTitleIsNotReportedFailed() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, OLD)))
                .serve(detailUrl("1"), detail("1", null, "https://x.example/1"));
        assertThat(fetch(http).failedSourceJobIds()).isEmpty();
    }

    @Test
    void aListIdThatIsNotAStringOrWholeNumberIsSkippedWithNoRequest() {
        StubHttp http = StubHttp.empty().serve(ROOT, list(
                entry("true", "Product Designer", OLD, OLD), entry("1.5", "Product Designer", OLD, OLD),
                entry("{}", "Product Designer", OLD, OLD), entry("[1]", "Product Designer", OLD, OLD),
                entry("7", "Product Designer", OLD, OLD)))
                .serve(detailUrl("7"), detail("7", "Product Designer", "https://x.example/7"));
        BoardResult result = fetch(http);
        assertThat(http.requests()).containsExactly(ROOT, detailUrl("7"));
        assertThat(result.failedSourceJobIds()).isEmpty();
    }

    @Test
    void anUnreadableDetailSkipsThatPostingOnly() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, OLD), entry("2", "Brand Designer", OLD, OLD)))
                .serve(detailUrl("1"), "not json")
                .serve(detailUrl("2"), detail("2", "Brand Designer", "https://x.example/2"));
        BoardResult result = fetch(http);
        assertThat(result.postings()).extracting(RawPosting::sourceJobId).containsExactly("2");
        assertThat(result.failedSourceJobIds()).containsExactly("1");
    }

    // ---- detail gate: spec 5.1, gated on the source's own updated_at ----

    private static KnownPostings knowing(String id, Instant stamp) {
        return found -> found.equals(id) ? Optional.of(new KnownPosting(stamp)) : Optional.empty();
    }

    @Test
    void anUnchangedUpdatedAtSkipsTheDetailAndReportsTheId() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, "2026-10-27T13:40:12-04:00")));
        BoardResult result = fetch(http, knowing("1", Instant.parse("2026-10-27T17:40:12Z")));

        assertThat(result.postings()).isEmpty();
        assertThat(result.unchangedSourceJobIds()).containsExactly("1");
        assertThat(http.requests()).containsExactly(ROOT);
    }

    @Test
    void aChangedUpdatedAtFetchesTheDetail() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("1", "Product Designer", OLD, "2026-10-27T13:40:12-04:00")))
                .serve(detailUrl("1"), detail("1", "Product Designer", "https://x.example/1"));
        BoardResult result = fetch(http, knowing("1", Instant.parse("2026-10-27T17:40:11Z")));

        assertThat(result.postings()).hasSize(1);
        assertThat(result.unchangedSourceJobIds()).isEmpty();
        assertThat(result.postings().get(0).sourceUpdatedAt()).isEqualTo(Instant.parse("2026-10-27T17:40:12Z"));
    }

    @Test
    void anUnknownPostingOrOneStoredWithoutAStampFetchesTheDetail() {
        for (KnownPostings known : List.of(RawFixtures.NOTHING_KNOWN, knowing("1", null))) {
            StubHttp http = StubHttp.empty()
                    .serve(ROOT, list(entry("1", "Product Designer", OLD, "2026-10-27T13:40:12-04:00")))
                    .serve(detailUrl("1"), detail("1", "Product Designer", "https://x.example/1"));
            BoardResult result = fetch(http, known);
            assertThat(result.postings()).hasSize(1);
            assertThat(result.unchangedSourceJobIds()).isEmpty();
        }
    }

    @Test
    void aListWithoutUpdatedAtAlwaysFetchesTheDetail() {
        StubHttp http = StubHttp.empty()
                .serve(ROOT, "{\"jobs\":[{\"id\":1,\"title\":\"Product Designer\"}]}")
                .serve(detailUrl("1"), detail("1", "Product Designer", "https://x.example/1"));
        // Even a stored stamp of null (nothing to compare) must not count as "unchanged".
        BoardResult result = fetch(http, knowing("1", null));
        assertThat(result.postings()).hasSize(1);
        assertThat(result.unchangedSourceJobIds()).isEmpty();
        assertThat(result.postings().get(0).sourceUpdatedAt()).isNull();
    }

    @Test
    void theGateLooksUpTheRawSourceIdOnThisBoard() {
        List<String> asked = new ArrayList<>();
        StubHttp http = StubHttp.empty()
                .serve(ROOT, list(entry("7", "Product Designer", OLD, OLD)))
                .serve(detailUrl("7"), detail("7", "Product Designer", "https://x.example/7"));
        fetch(http, id -> {
            asked.add(id);
            return Optional.empty();
        });
        assertThat(asked).containsExactly("7");
    }

    // ---- field mapping ----

    @Test
    void postedFallsBackToUpdatedAtAndAMissingLocationIsEmpty() {
        String body = "{\"id\":1,\"title\":\"Product Designer\",\"absolute_url\":\"https://x.example/1\","
                + "\"updated_at\":\"2026-02-03T04:05:06Z\",\"content\":\"\"}";
        StubHttp http = StubHttp.empty().serve(ROOT, list(entry("1", "Product Designer", OLD, OLD))).serve(detailUrl("1"), body);
        RawPosting p = fetch(http).postings().get(0);
        assertThat(p.postedRaw()).isEqualTo("2026-02-03T04:05:06Z");
        assertThat(p.location()).isEmpty();
        assertThat(p.workplace()).isEmpty();
    }

    @Test
    void statedPayIsTheFirstSaneUsdRangeOfAtLeastThirtyThousand() {
        String body = "{\"id\":1,\"title\":\"Product Designer\",\"absolute_url\":\"https://x.example/1\",\"pay_input_ranges\":["
                + range("USD", 2_999_999, 5_000_000) + "," + range("GBP", 9_000_000, 11_000_000) + ","
                + range("USD", 9_000_000, 8_000_000) + "," + range("USD", 3_000_000, 100_000_000_000_000L) + ","
                + range("USD", 9_000_000, 11_000_050) + "," + range("USD", 12_000_000, 15_000_000) + "]}";
        StubHttp http = StubHttp.empty().serve(ROOT, list(entry("1", "Product Designer", OLD, OLD))).serve(detailUrl("1"), body);
        assertThat(fetch(http).postings().get(0).statedSalary()).isEqualTo(
                new Salary(new BigDecimal("90000.00"), new BigDecimal("110000.50"), "USD", PayPeriod.YEAR));
    }

    private static String range(String currency, long min, long max) {
        return "{\"currency_type\":\"" + currency + "\",\"min_cents\":" + min + ",\"max_cents\":" + max + "}";
    }

    @Test
    void descriptionIsDecodedOnceAndPassedAsHtml() {
        StubHttp http = StubHttp.empty().serve(ROOT, list(entry("1", "Product Designer", OLD, OLD)))
                .serve(detailUrl("1"), detail("1", "Product Designer", "https://x.example/1"));
        RawPosting p = fetch(http).postings().get(0);
        assertThat(p.descriptionHtml()).isEqualTo("<p>Design things.</p>");
        assertThat(p.descriptionPlain()).isNull();
    }

    @Test
    void rawPayloadIsValidJsonHoldingTheListEntryAndTheDetail() throws Exception {
        RawPosting p = RawFixtures.fetch("greenhouse-figma").postings().get(1);
        JsonNode raw = JSON.readTree(p.rawPayload());
        assertThat(raw.fieldNames()).toIterable().containsExactly("list", "detail");
        assertThat(raw.at("/list/id").asLong()).isEqualTo(6201114004L);
        assertThat(raw.at("/list/updated_at").asText()).isEqualTo("2026-10-27T13:40:12-04:00");
        assertThat(raw.at("/detail/id").asLong()).isEqualTo(6201114004L);
        assertThat(raw.at("/detail/content").asText()).startsWith("&lt;div class=&quot;content-intro&quot;");
    }

    @Test
    void anOversizedRawPayloadIsStoredAsEmptyNotTruncated() {
        String big = "x".repeat(RawPosting.MAX_RAW_PAYLOAD);
        String body = "{\"id\":1,\"title\":\"Product Designer\",\"absolute_url\":\"https://x.example/1\",\"content\":\"" + big + "\"}";
        StubHttp http = StubHttp.empty().serve(ROOT, list(entry("1", "Product Designer", OLD, OLD))).serve(detailUrl("1"), body);
        RawPosting p = fetch(http).postings().get(0);
        assertThat(p.rawPayload()).isEmpty();
        assertThat(p.title()).isEqualTo("Product Designer");
    }

    @Test
    void aPayloadJustUnderTheCapIsKept() {
        String body = "{\"id\":1,\"title\":\"Product Designer\",\"absolute_url\":\"https://x.example/1\",\"content\":\"@@\"}";
        String entry = entry("1", "Product Designer", OLD, OLD);
        // Pad the detail so list + detail serialise to exactly the cap.
        int fixed = ("{\"list\":" + entry + ",\"detail\":" + body + "}").length();
        String padded = body.replace("@@", "x".repeat(2 + RawPosting.MAX_RAW_PAYLOAD - fixed));
        StubHttp http = StubHttp.empty().serve(ROOT, list(entry)).serve(detailUrl("1"), padded);
        assertThat(fetch(http).postings().get(0).rawPayload()).hasSize(RawPosting.MAX_RAW_PAYLOAD);
    }

    @Test
    void refusesABoardOfAnotherProvider() {
        assertThatThrownBy(() -> new GreenhouseAdapter(StubHttp.empty(), RawFixtures.CLOCK)
                .fetch(new Board("lever", "acme", "Acme"), RawFixtures.NOTHING_KNOWN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reportsItsProvider() {
        assertThat(new GreenhouseAdapter(StubHttp.empty(), RawFixtures.CLOCK).provider()).isEqualTo("greenhouse");
    }
}
