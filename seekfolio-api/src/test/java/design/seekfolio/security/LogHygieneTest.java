package design.seekfolio.security;

import java.util.Map;

import design.seekfolio.contacts.ContactsProperties;
import design.seekfolio.contacts.HunterController;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.adapters.StubHttp;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Hunter's answer is contact data and its key is a credential: neither may reach a log at any level,
 * on success or on failure. This class covers the application's own loggers; the framework's loggers
 * (which print response bodies at DEBUG unless configured not to) are covered under the real
 * configuration in {@code ConfiguredLoggingTest}. The crawl-side canaries (posting text, database password) are in
 * {@code LogHygieneIT}, which needs a database.
 */
class LogHygieneTest {

    private static final String KEY = "CANARY-HUNTERKEY-0b7d";
    private static final String EMAIL = "canary-contact-8e21@figma.com";
    private static final String PERSON = "Canary Personname";
    private static final String SEARCH = "https://api.hunter.io/v2/domain-search?domain=figma.com"
            + "&department=design%2Chr&verification_status=valid&limit=10&api_key=" + KEY;

    private static final String ANSWER = "{\"data\":{\"emails\":[{\"value\":\"" + EMAIL + "\",\"type\":\"personal\","
            + "\"confidence\":91,\"first_name\":\"Canary\",\"last_name\":\"Personname\",\"position\":\"Head of Design\","
            + "\"department\":\"design\",\"verification\":{\"status\":\"valid\",\"date\":\"2026-11-02\"},"
            + "\"sources\":[{\"uri\":\"https://figma.com/team\"}]}]}}";

    private static MockMvc mvc(StubHttp http) {
        var beans = new StaticListableBeanFactory(Map.of("http", (PoliteHttpClient) http));
        var controller = new HunterController(new ContactsProperties(true, KEY), beans.getBeanProvider(PoliteHttpClient.class));
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    private static void lookup(MockMvc mvc) throws Exception {
        mvc.perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"));
    }

    private static void assertNoContactDataIn(String logs) {
        assertThat(logs).doesNotContain(KEY, EMAIL, PERSON, "Canary", "Head of Design", "api_key");
    }

    @Test
    void hunterResponsesAreNeverLogged() throws Exception {
        try (LogCapture logs = new LogCapture("design.seekfolio")) {
            MockMvc mvc = mvc(StubHttp.empty().serve(SEARCH, ANSWER));
            var answer = mvc.perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                    .andReturn().getResponse().getContentAsString();

            assertThat(answer).as("the caller does get the contact").contains(EMAIL);
            assertNoContactDataIn(logs.text());
        }
    }

    @Test
    void aFailedLookupLogsNeitherTheKeyNorWhatTheClientSaid() throws Exception {
        String leaky = "GET " + SEARCH + " failed: body was " + ANSWER;
        try (LogCapture logs = new LogCapture("design.seekfolio")) {
            lookup(mvc(StubHttp.empty().fail(SEARCH, 401)));
            lookup(mvc(StubHttp.empty().fail(SEARCH, 429)));
            lookup(mvc(StubHttp.empty().crash(SEARCH, new IllegalStateException(leaky))));
            lookup(mvc(StubHttp.empty().serve(SEARCH, "not json " + EMAIL + " " + KEY)));

            assertNoContactDataIn(logs.text());
        }
    }

    @Test
    void theKeyIsNeverInTheResponseEither() throws Exception {
        MockMvc ok = mvc(StubHttp.empty().serve(SEARCH, ANSWER));
        MockMvc failing = mvc(StubHttp.empty().crash(SEARCH, new IllegalStateException(SEARCH)));

        for (MockMvc mvc : new MockMvc[] {ok, failing}) {
            var response = mvc.perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                    .andReturn().getResponse();
            assertThat(response.getContentAsString()).doesNotContain(KEY, "api_key");
            assertThat(response.getHeaderNames()).allSatisfy(name ->
                    assertThat(String.valueOf(response.getHeaders(name))).doesNotContain(KEY));
        }
    }

    @Test
    void theConfigurationObjectDoesNotPrintTheKey() {
        assertThat(new ContactsProperties(true, KEY).toString()).doesNotContain(KEY);
    }
}
