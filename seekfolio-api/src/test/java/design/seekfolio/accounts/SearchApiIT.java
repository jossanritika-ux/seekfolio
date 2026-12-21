package design.seekfolio.accounts;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Saved searches and the alert setting through the real application: round trips, the CSRF rule, the limit, other users. */
class SearchApiIT extends StateIntegrationTest {

    private static final String SEARCH = """
            {"name":"Seattle designers","filters":{"titles":["Product Designer"],"countries":["us"],"cities":["Seattle"],
             "workMode":"remote","minPay":120000}}""";

    @Test
    void aNewUserHasNoSearchesAndAnAnonymousRequestIsRefused() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(getAs(ann, "/api/me/searches")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().json("[]", true));
        mvc.perform(from(get("/api/me/searches"))).andExpect(status().isUnauthorized());
        mvc.perform(from(post("/api/me/searches")).content(SEARCH)).andExpect(status().isUnauthorized());
        mvc.perform(from(put("/api/me/alerts")).content("{\"frequency\":\"OFF\"}")).andExpect(status().isUnauthorized());
        mvc.perform(from(delete("/api/me/searches/" + UUID.randomUUID()))).andExpect(status().isUnauthorized());
    }

    @Test
    void aSearchRoundTripsNormalisedAndIsListedOldestFirst() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(postAs(ann, "/api/me/searches", SEARCH)).andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.name").value("Seattle designers"))
                .andExpect(jsonPath("$.filters.countries[0]").value("US"))
                .andExpect(jsonPath("$.filters.minPay").value(120000))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.createdAt").isNotEmpty());
        clock.advance(java.time.Duration.ofMinutes(1));
        mvc.perform(postAs(ann, "/api/me/searches", "{\"name\":\"Engineers\",\"filters\":{\"families\":[\"tech\"]}}"))
                .andExpect(status().isCreated());

        mvc.perform(getAs(ann, "/api/me/searches")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].name").value("Seattle designers"))
                .andExpect(jsonPath("$[0].filters.workMode").value("remote"))
                .andExpect(jsonPath("$[1].filters.families[0]").value("tech"));
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM saved_searches", Integer.class)).isEqualTo(2);
    }

    @Test
    void everyChangeNeedsTheCsrfHeader() throws Exception {
        Caller ann = caller("ann@example.com");
        mvc.perform(from(post("/api/me/searches")).cookie(ann.cookie()).contentType("application/json").content(SEARCH))
                .andExpect(status().isForbidden()).andExpect(content().json("{\"error\":\"csrf\"}", true));
        mvc.perform(from(put("/api/me/alerts")).cookie(ann.cookie()).contentType("application/json").content("{\"frequency\":\"OFF\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(from(delete("/api/me/searches/" + UUID.randomUUID())).cookie(ann.cookie())).andExpect(status().isForbidden());

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM saved_searches", Integer.class)).isZero();
    }

    @Test
    void aTwentyFirstSearchIsRefusedAsALimitAndDeletingMakesRoom() throws Exception {
        Caller ann = caller("ann@example.com");
        String first = null;
        for (int n = 1; n <= 20; n++) {
            String id = idOf(mvc.perform(postAs(ann, "/api/me/searches",
                    "{\"name\":\"s" + n + "\",\"filters\":{\"titles\":[\"t" + n + "\"]}}")).andExpect(status().isCreated()).andReturn());
            first = first == null ? id : first;
        }

        mvc.perform(postAs(ann, "/api/me/searches", SEARCH)).andExpect(status().isConflict())
                .andExpect(content().json("{\"error\":\"limit_reached\"}", true));
        mvc.perform(deleteAs(ann, "/api/me/searches/" + first)).andExpect(status().isNoContent());
        mvc.perform(postAs(ann, "/api/me/searches", SEARCH)).andExpect(status().isCreated());
    }

    @Test
    void anotherUsersSearchIsNotFoundForDeleteAndNeverListed() throws Exception {
        Caller ann = caller("ann@example.com");
        Caller bob = caller("bob@example.com");
        String annsSearch = idOf(mvc.perform(postAs(ann, "/api/me/searches", SEARCH)).andReturn());

        mvc.perform(deleteAs(bob, "/api/me/searches/" + annsSearch)).andExpect(status().isNotFound())
                .andExpect(content().json("{\"error\":\"not_found\"}", true));
        mvc.perform(deleteAs(bob, "/api/me/searches/" + UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(deleteAs(bob, "/api/me/searches/not-an-id")).andExpect(status().isNotFound());
        mvc.perform(getAs(bob, "/api/me/searches")).andExpect(content().json("[]", true));
        mvc.perform(getAs(ann, "/api/me/searches")).andExpect(jsonPath("$.length()").value(1));

        mvc.perform(deleteAs(ann, "/api/me/searches/" + annsSearch)).andExpect(status().isNoContent());
        mvc.perform(deleteAs(ann, "/api/me/searches/" + annsSearch)).andExpect(status().isNotFound());
    }

    @Test
    void aHostileBodyIsRefusedWithAFixedCodeAndNeverEchoed() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(postAs(ann, "/api/me/searches", "{\"name\":\"x\",\"filters\":{\"titles\":[\"x\"],\"secret-field\":1}}"))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"error\":\"invalid\"}", true));
        mvc.perform(postAs(ann, "/api/me/searches", "{\"name\":\"a\\u0000b\",\"filters\":{\"titles\":[\"x\"]}}"))
                .andExpect(status().isBadRequest());
        mvc.perform(postAs(ann, "/api/me/searches", "{\"name\":\"x\",\"filters\":{\"families\":[\"admin\"]}}"))
                .andExpect(status().isBadRequest());
        mvc.perform(postAs(ann, "/api/me/searches", "{\"name\":\"x\",\"filters\":{}}")).andExpect(status().isBadRequest());
        mvc.perform(postAs(ann, "/api/me/searches", "{\"name\":\"x\",\"filters\":{\"titles\":[\"" + "t".repeat(70_000) + "\"]}}"))
                .andExpect(status().isPayloadTooLarge()).andExpect(content().json("{\"error\":\"too_large\"}", true));
        mvc.perform(postAs(ann, "/api/me/searches", "{\"name\":\"x\",\"filters\":{\"titles\":[\"'; DROP TABLE saved_searches; --\"]}}"))
                .andExpect(status().isCreated());

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM saved_searches", Integer.class)).isEqualTo(1);
    }

    @Test
    void theAlertFrequencyCanBeChangedAndSwitchedOffAndBackOn() throws Exception {
        Caller ann = caller("ann@example.com");
        mvc.perform(getAs(ann, "/api/me")).andExpect(jsonPath("$.alertFrequency").value("OFF"))
                .andExpect(jsonPath("$.alertConsentAt").value(org.hamcrest.Matchers.nullValue()));

        mvc.perform(putAs(ann, "/api/me/alerts", "{\"frequency\":\"WEEKLY\"}")).andExpect(status().isOk())
                .andExpect(content().json("{\"frequency\":\"WEEKLY\"}", true));
        mvc.perform(getAs(ann, "/api/me")).andExpect(jsonPath("$.alertFrequency").value("WEEKLY"));
        String consent = consentOf(ann);
        assertThat(consent).isNotNull();
        mvc.perform(putAs(ann, "/api/me/alerts", "{\"frequency\":\"OFF\"}")).andExpect(status().isOk());
        mvc.perform(getAs(ann, "/api/me")).andExpect(jsonPath("$.alertFrequency").value("OFF"))
                .andExpect(jsonPath("$.alertConsentAt").value(consent));
        mvc.perform(putAs(ann, "/api/me/alerts", "{\"frequency\":\"AFTER_CRAWL\"}")).andExpect(status().isOk());
        mvc.perform(getAs(ann, "/api/me")).andExpect(jsonPath("$.alertFrequency").value("AFTER_CRAWL"));
    }

    private String consentOf(Caller who) throws Exception {
        return com.jayway.jsonpath.JsonPath.read(
                mvc.perform(getAs(who, "/api/me")).andReturn().getResponse().getContentAsString(), "$.alertConsentAt");
    }

    @Test
    void anUnknownFrequencyOrExtraFieldIsRefusedAndTheSettingIsKept() throws Exception {
        Caller ann = caller("ann@example.com");

        for (String bad : new String[] {"{\"frequency\":\"HOURLY\"}", "{\"frequency\":\"daily\"}", "{}", "{\"frequency\":null}",
                "{\"frequency\":\"DAILY\",\"userId\":\"x\"}", "[]"}) {
            mvc.perform(putAs(ann, "/api/me/alerts", bad)).andExpect(status().isBadRequest())
                    .andExpect(content().json("{\"error\":\"invalid\"}", true));
        }
        mvc.perform(getAs(ann, "/api/me")).andExpect(jsonPath("$.alertFrequency").value("OFF"))
                .andExpect(jsonPath("$.alertConsentAt").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void theAlertSettingIsTheSessionsUsersAndNoRequestNamesAnother() throws Exception {
        Caller ann = caller("ann@example.com");
        Caller bob = caller("bob@example.com");

        mvc.perform(putAs(ann, "/api/me/alerts", "{\"frequency\":\"OFF\"}")).andExpect(status().isOk());

        mvc.perform(getAs(bob, "/api/me")).andExpect(jsonPath("$.alertFrequency").value("OFF"));
    }
}
