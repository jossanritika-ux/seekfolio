package design.seekfolio.contacts;

import java.util.Map;

import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.adapters.StubHttp;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HunterControllerTest {

    private static final String KEY = "k3y-secret";
    private static final String FIGMA_SEARCH = "https://api.hunter.io/v2/domain-search?domain=figma.com"
            + "&department=design%2Chr&verification_status=valid&limit=10&api_key=" + KEY;

    private static final String HUNTER_ANSWER = """
            {"data": {"emails": [
              {"value": "ada@figma.com", "type": "personal", "confidence": 94, "first_name": "Ada", "last_name": "Lovelace",
               "position": "Head of Design", "department": "design",
               "verification": {"status": "valid", "date": "2026-11-02"},
               "sources": [{"uri": "https://figma.com/team"}, {"uri": "http://insecure.example/x"},
                           {"uri": "https://a.example/1"}, {"uri": "https://b.example/2"}]},
              {"value": "jobs@figma.com", "type": "generic", "verification": {"status": "valid"}},
              {"value": "bob@figma.com", "type": "personal", "verification": {"status": "accept_all"}},
              {"value": "cy@figma.com", "type": "personal", "first_name": "Cy"}
            ]}}
            """;

    private static MockMvc mvc(boolean enabled, String key, StubHttp http) {
        var beans = new StaticListableBeanFactory(Map.of("http", (PoliteHttpClient) http));
        var controller = new HunterController(new ContactsProperties(enabled, key), beans.getBeanProvider(PoliteHttpClient.class));
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    private static MockMvc enabled(StubHttp http) {
        return mvc(true, KEY, http);
    }

    @Test
    void returns503NoKeyWhenFeatureDisabled() throws Exception {
        StubHttp http = StubHttp.empty();
        mvc(false, KEY, http).perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().json("{\"error\":\"no_key\"}", true));
    }

    @Test
    void returns503NoKeyWhenEnabledWithoutAKey() throws Exception {
        StubHttp http = StubHttp.empty();
        mvc(true, "  ", http).perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().json("{\"error\":\"no_key\"}", true));
        assertThat(http.requests()).isEmpty();
    }

    @Test
    void neverCallsHunterWhileDisabled() throws Exception {
        StubHttp http = StubHttp.empty().serve(FIGMA_SEARCH, HUNTER_ANSWER);
        MockMvc disabled = mvc(false, KEY, http);
        for (String domain : new String[] {"figma.com", "stripe.com", "evil.example", ""}) {
            disabled.perform(get("/api/hunter").param("domain", domain).header("X-SeekFolio", "1"));
        }
        disabled.perform(get("/api/hunter").param("domain", "figma.com"));
        assertThat(http.requests()).isEmpty();
    }

    @Test
    void rejectsDomainOutsideTheAllowList() throws Exception {
        StubHttp http = StubHttp.empty();
        for (String domain : new String[] {"evil.example", "FIGMA.COM", "figma.com.evil.example", ""}) {
            enabled(http).perform(get("/api/hunter").param("domain", domain).header("X-SeekFolio", "1"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().json("{\"error\":\"unknown_domain\"}", true));
        }
        enabled(http).perform(get("/api/hunter").header("X-SeekFolio", "1")).andExpect(status().isBadRequest());
        assertThat(http.requests()).isEmpty();
    }

    @Test
    void allowListIsExactlyThePrototypeCompanies() {
        assertThat(HunterController.DOMAINS).hasSize(24).contains("figma.com", "expediagroup.com", "datadoghq.com", "mongodb.com");
    }

    @Test
    void rejectsRequestMissingTheXSeekFolioHeader() throws Exception {
        StubHttp http = StubHttp.empty().serve(FIGMA_SEARCH, HUNTER_ANSWER);
        enabled(http).perform(get("/api/hunter").param("domain", "figma.com")).andExpect(status().isForbidden());
        enabled(http).perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "0"))
                .andExpect(status().isForbidden());
        // The header is checked before the domain, as in the prototype.
        enabled(http).perform(get("/api/hunter").param("domain", "evil.example")).andExpect(status().isForbidden());
        assertThat(http.requests()).isEmpty();
    }

    @Test
    void returnsOnlyValidPersonalAddressesWhenEnabled() throws Exception {
        StubHttp http = StubHttp.empty().serve(FIGMA_SEARCH, HUNTER_ANSWER);
        enabled(http).perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.domain").value("figma.com"))
                .andExpect(jsonPath("$.test").value(false))
                .andExpect(jsonPath("$.people.length()").value(1))
                .andExpect(jsonPath("$.people[0].name").value("Ada Lovelace"))
                .andExpect(jsonPath("$.people[0].email").value("ada@figma.com"))
                .andExpect(jsonPath("$.people[0].position").value("Head of Design"))
                .andExpect(jsonPath("$.people[0].department").value("design"))
                .andExpect(jsonPath("$.people[0].confidence").value(94))
                .andExpect(jsonPath("$.people[0].checked").value("2026-11-02"))
                .andExpect(jsonPath("$.people[0].sources.length()").value(2))
                .andExpect(jsonPath("$.people[0].sources[0]").value("https://figma.com/team"))
                .andExpect(jsonPath("$.people[0].sources[1]").value("https://a.example/1"));
        assertThat(http.requests()).containsExactly(FIGMA_SEARCH);
    }

    @Test
    void theKeyIsNeverReturnedToTheBrowser() throws Exception {
        StubHttp http = StubHttp.empty().serve(FIGMA_SEARCH, HUNTER_ANSWER);
        MockMvc mvc = enabled(http);
        for (int i = 0; i < 2; i++) {
            String body = mvc.perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain(KEY);
        }
        assertThat(new ContactsProperties(true, KEY).toString()).doesNotContain(KEY);
    }

    @Test
    void aSecondLookupOfTheSameDomainSpendsNoSearch() throws Exception {
        StubHttp http = StubHttp.empty().serve(FIGMA_SEARCH, HUNTER_ANSWER);
        MockMvc mvc = enabled(http);
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1")).andExpect(status().isOk());
        }
        assertThat(http.requests()).hasSize(1);
    }

    @Test
    void aTestKeyIsFlaggedSoThePageCanSayTheResultsAreDummies() throws Exception {
        String url = FIGMA_SEARCH.replace(KEY, "test-api-key");
        StubHttp http = StubHttp.empty().serve(url, HUNTER_ANSWER);
        mvc(true, "test-api-key", http).perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(jsonPath("$.test").value(true));
    }

    @Test
    void anEmptyAnswerIsAnEmptyListNotAnError() throws Exception {
        StubHttp http = StubHttp.empty().serve(FIGMA_SEARCH, "{\"data\": {}}");
        enabled(http).perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.people.length()").value(0));
    }

    @Test
    void mapsHunterFailuresToTheKeysTheBrowserKnows() throws Exception {
        assertFailure(401, "bad_key");
        assertFailure(403, "rate_limit");
        assertFailure(429, "quota");
        assertFailure(500, "hunter_error");
    }

    private void assertFailure(int hunterStatus, String key) throws Exception {
        StubHttp http = StubHttp.empty().fail(FIGMA_SEARCH, hunterStatus);
        enabled(http).perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(status().isBadGateway())
                .andExpect(content().json("{\"error\":\"" + key + "\",\"status\":" + hunterStatus + "}", true));
    }

    @Test
    void anUnreachableOrUnreadableHunterIsReportedAsUnreachableAndNotCached() throws Exception {
        StubHttp http = StubHttp.empty().crash(FIGMA_SEARCH, new IllegalStateException(KEY));
        MockMvc mvc = enabled(http);
        mvc.perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(status().isBadGateway())
                .andExpect(content().json("{\"error\":\"unreachable\"}", true));

        StubHttp garbled = StubHttp.empty().serve(FIGMA_SEARCH, "<html>not json");
        enabled(garbled).perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(status().isBadGateway())
                .andExpect(content().json("{\"error\":\"unreachable\"}", true));

        // A failure is not remembered: the same controller succeeds once Hunter answers.
        StubHttp flaky = StubHttp.empty().fail(FIGMA_SEARCH, 500);
        MockMvc again = enabled(flaky);
        again.perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(status().isBadGateway());
        flaky.serve(FIGMA_SEARCH, HUNTER_ANSWER);
        again.perform(get("/api/hunter").param("domain", "figma.com").header("X-SeekFolio", "1"))
                .andExpect(status().isOk());
    }
}
