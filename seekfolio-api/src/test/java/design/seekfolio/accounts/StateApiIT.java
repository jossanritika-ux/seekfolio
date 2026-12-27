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

/** Saved state through the real application and database: round trips, the CSRF rule, the limits, hostile text. */
class StateApiIT extends StateIntegrationTest {

    private static final String PROFILE = """
            {"name":"Ann","title":"Product Designer","skills":["Figma","Research"],"years":7,
             "email":"ann@example.com","site":"https://ann.example","location":"Berlin"}""";

    private static final String RESUME = """
            {"lines":["Ann Lee","Product Designer at Acme"],"fileName":"ann.pdf"}""";

    @Test
    void aNewUserHasEmptyState() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.profile").value((Object) null))
                .andExpect(jsonPath("$.resume").value((Object) null))
                .andExpect(jsonPath("$.fitRules").value((Object) null))
                .andExpect(jsonPath("$.saved").isEmpty())
                .andExpect(jsonPath("$.applications").isEmpty());
    }

    @Test
    void theStateNeedsASession() throws Exception {
        mvc.perform(from(get("/api/me/state"))).andExpect(status().isUnauthorized());
        mvc.perform(from(put("/api/me/state/profile")).content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(from(put("/api/me/state/resume")).content(RESUME)).andExpect(status().isUnauthorized());
        mvc.perform(from(delete("/api/me/state/resume"))).andExpect(status().isUnauthorized());
        mvc.perform(from(post("/api/me/saved/a"))).andExpect(status().isUnauthorized());
    }

    @Test
    void theProfileRoundTripsAndIsReplacedWhole() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(putAs(ann, "/api/me/state/profile", PROFILE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Ann"));
        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.profile.name").value("Ann"))
                .andExpect(jsonPath("$.profile.skills[1]").value("Research"))
                .andExpect(jsonPath("$.profile.years").value(7));

        mvc.perform(putAs(ann, "/api/me/state/profile", "{\"name\":\"Ann B\"}")).andExpect(status().isOk());
        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.profile.name").value("Ann B"))
                .andExpect(jsonPath("$.profile.title").doesNotExist());
    }

    @Test
    void theResumeRoundTripsIsReplacedWholeAndDeleted() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(putAs(ann, "/api/me/state/resume", RESUME))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.lines[1]").value("Product Designer at Acme"))
                .andExpect(jsonPath("$.fileName").value("ann.pdf"))
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());
        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.resume.lines.length()").value(2))
                .andExpect(jsonPath("$.resume.fileName").value("ann.pdf"))
                .andExpect(jsonPath("$.resume.updatedAt").isNotEmpty());

        mvc.perform(putAs(ann, "/api/me/state/resume", "{\"lines\":[\"Only line\"],\"fileName\":\"new.docx\"}")).andExpect(status().isOk());
        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.resume.lines.length()").value(1))
                .andExpect(jsonPath("$.resume.fileName").value("new.docx"));
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM resumes", Integer.class)).isEqualTo(1);

        mvc.perform(deleteAs(ann, "/api/me/state/resume")).andExpect(status().isNoContent());
        mvc.perform(deleteAs(ann, "/api/me/state/resume")).andExpect(status().isNoContent());
        mvc.perform(getAs(ann, "/api/me/state")).andExpect(jsonPath("$.resume").value((Object) null));
    }

    @Test
    void aRefusedResumeIsAnsweredWithAFixedCodeAndStoresNothing() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(putAs(ann, "/api/me/state/resume", "{\"lines\":[],\"fileName\":\"a.pdf\"}"))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"error\":\"invalid\"}", true));
        mvc.perform(putAs(ann, "/api/me/state/resume", "{\"lines\":[\"secret text\"],\"fileName\":\"a.pdf\",\"x\":1}"))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"error\":\"invalid\"}", true));
        mvc.perform(putAs(ann, "/api/me/state/resume", "{\"lines\":[\"" + "x".repeat(70_000) + "\"],\"fileName\":\"a.pdf\"}"))
                .andExpect(status().isPayloadTooLarge()).andExpect(content().json("{\"error\":\"too_large\"}", true));

        mvc.perform(getAs(ann, "/api/me/state")).andExpect(jsonPath("$.resume").value((Object) null));
    }

    @Test
    void theFitRulesRoundTripWithTheirVersion() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(putAs(ann, "/api/me/state/fit-rules", "{\"version\":2,\"titles\":[\"Product Designer\"],\"salaryFloor\":90000}"))
                .andExpect(status().isOk());
        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.fitRules.version").value(2))
                .andExpect(jsonPath("$.fitRules.titles[0]").value("Product Designer"))
                .andExpect(jsonPath("$.fitRules.salaryFloor").value(90000));
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT version FROM fit_rules", Integer.class)).isEqualTo(2);
    }

    @Test
    void savingAJobIsIdempotentAndUnsavingTwiceIsNotFound() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(postAs(ann, "/api/me/saved/gh-figma-1")).andExpect(status().isNoContent());
        mvc.perform(postAs(ann, "/api/me/saved/gh-figma-1")).andExpect(status().isNoContent());
        mvc.perform(postAs(ann, "/api/me/saved/lv-acme_2")).andExpect(status().isNoContent());
        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.saved.length()").value(2))
                .andExpect(jsonPath("$.saved[?(@ == 'gh-figma-1')]").exists());

        mvc.perform(deleteAs(ann, "/api/me/saved/gh-figma-1")).andExpect(status().isNoContent());
        mvc.perform(deleteAs(ann, "/api/me/saved/gh-figma-1"))
                .andExpect(status().isNotFound()).andExpect(content().json("{\"error\":\"not_found\"}", true));
        mvc.perform(getAs(ann, "/api/me/state")).andExpect(jsonPath("$.saved.length()").value(1));
    }

    @Test
    void anApplicationIsCreatedChangedAndRemoved() throws Exception {
        Caller ann = caller("ann@example.com");

        var created = mvc.perform(postAs(ann, "/api/me/applications",
                        "{\"jobId\":\"gh-figma-1\",\"status\":\"Applied\",\"timeline\":[{\"at\":\"2026-12-01\",\"event\":\"applied\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.jobId").value("gh-figma-1"))
                .andExpect(jsonPath("$.status").value("Applied"))
                .andExpect(jsonPath("$.timeline[0].event").value("applied"))
                .andReturn();
        String id = idOf(created);

        mvc.perform(putAs(ann, "/api/me/applications/" + id, "{\"status\":\"Interview\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("Interview"))
                .andExpect(jsonPath("$.timeline[0].event").value("applied"));
        mvc.perform(putAs(ann, "/api/me/applications/" + id,
                        "{\"status\":\"Replied\",\"timeline\":[{\"at\":\"2026-12-05\",\"event\":\"reply\"}]}"))
                .andExpect(jsonPath("$.timeline[0].event").value("reply"));
        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.applications.length()").value(1))
                .andExpect(jsonPath("$.applications[0].status").value("Replied"));

        mvc.perform(deleteAs(ann, "/api/me/applications/" + id)).andExpect(status().isNoContent());
        mvc.perform(deleteAs(ann, "/api/me/applications/" + id)).andExpect(status().isNotFound());
        mvc.perform(putAs(ann, "/api/me/applications/" + id, "{\"status\":\"Applied\"}")).andExpect(status().isNotFound());
        mvc.perform(getAs(ann, "/api/me/state")).andExpect(jsonPath("$.applications").isEmpty());
    }

    @Test
    void anIdThatIsNotAUuidIsNotFound() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(deleteAs(ann, "/api/me/applications/not-a-uuid")).andExpect(status().isNotFound());
        mvc.perform(putAs(ann, "/api/me/applications/not-a-uuid", "{\"status\":\"Applied\"}")).andExpect(status().isNotFound());
        mvc.perform(deleteAs(ann, "/api/me/saved/a b")).andExpect(status().isNotFound());
    }

    @Test
    void everyChangeWithoutTheCsrfHeaderOrWithAWrongOneIsForbidden() throws Exception {
        Caller ann = caller("ann@example.com");
        String id = idOf(mvc.perform(postAs(ann, "/api/me/applications", "{\"jobId\":\"a\",\"status\":\"Applied\"}")).andReturn());
        String csrf = "{\"error\":\"csrf\"}";

        for (var request : new org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder[] {
                put("/api/me/state/profile").content(PROFILE),
                put("/api/me/state/resume").content(RESUME),
                delete("/api/me/state/resume"),
                put("/api/me/state/fit-rules").content("{}"),
                post("/api/me/saved/gh-figma-1"),
                delete("/api/me/saved/gh-figma-1"),
                post("/api/me/applications").content("{\"jobId\":\"a\",\"status\":\"Applied\"}"),
                put("/api/me/applications/" + id).content("{\"status\":\"Offer\"}"),
                delete("/api/me/applications/" + id)}) {
            mvc.perform(from(request).cookie(ann.cookie()).contentType("application/json"))
                    .andExpect(status().isForbidden()).andExpect(content().json(csrf, true));
            mvc.perform(from(request).cookie(ann.cookie()).contentType("application/json")
                            .header(CsrfHeaderFilter.HEADER, "A".repeat(43)))
                    .andExpect(status().isForbidden()).andExpect(content().json(csrf, true));
        }

        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.profile").value((Object) null))
                .andExpect(jsonPath("$.saved").isEmpty())
                .andExpect(jsonPath("$.applications[0].status").value("Applied"));
    }

    @Test
    void refusedBodiesAreAnsweredWithAFixedCodeAndStoreNothing() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(putAs(ann, "/api/me/state/profile", "{\"name\":\"Ann\",\"isAdmin\":true}"))
                .andExpect(status().isBadRequest()).andExpect(content().json("{\"error\":\"invalid\"}", true));
        mvc.perform(putAs(ann, "/api/me/state/profile", "{\"name\":\"" + "x".repeat(2_001) + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(putAs(ann, "/api/me/state/fit-rules", "{\"a\":".repeat(10_000)))
                .andExpect(status().isBadRequest());
        mvc.perform(putAs(ann, "/api/me/state/fit-rules", "{\"a\":\"" + "x".repeat(70_000) + "\"}"))
                .andExpect(status().isPayloadTooLarge()).andExpect(content().json("{\"error\":\"too_large\"}", true));

        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.profile").value((Object) null))
                .andExpect(jsonPath("$.fitRules").value((Object) null));
    }

    @Test
    void theFiveHundredAndFirstSavedJobAndApplicationAreRefused() throws Exception {
        Caller ann = caller("ann@example.com");
        UUID user = jdbc.getJdbcTemplate().queryForObject("SELECT id FROM users", UUID.class);
        jdbc.getJdbcTemplate().update("INSERT INTO saved_jobs (user_id, job_id, saved_at) "
                + "SELECT ?, 'job-' || g, now() FROM generate_series(1, 500) g", user);
        jdbc.getJdbcTemplate().update("INSERT INTO applications (id, user_id, job_id, status, created_at, updated_at) "
                + "SELECT gen_random_uuid(), ?, 'job-' || g, 'Applied', now(), now() FROM generate_series(1, 500) g", user);

        mvc.perform(postAs(ann, "/api/me/saved/one-too-many"))
                .andExpect(status().isConflict()).andExpect(content().json("{\"error\":\"limit_reached\"}", true));
        mvc.perform(postAs(ann, "/api/me/saved/job-7")).andExpect(status().isNoContent());
        mvc.perform(postAs(ann, "/api/me/applications", "{\"jobId\":\"x\",\"status\":\"Applied\"}"))
                .andExpect(status().isConflict()).andExpect(content().json("{\"error\":\"limit_reached\"}", true));

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM saved_jobs", Integer.class)).isEqualTo(500);
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM applications", Integer.class)).isEqualTo(500);
    }

    @Test
    void hostileTextIsStoredAndReturnedVerbatim() throws Exception {
        Caller ann = caller("ann@example.com");
        String hostile = "Robert'); DROP TABLE profiles;-- :name ?";

        mvc.perform(putAs(ann, "/api/me/state/profile", "{\"name\":\"" + hostile + "\"}")).andExpect(status().isOk());
        mvc.perform(putAs(ann, "/api/me/state/fit-rules", "{\"note\":\"" + hostile + "\"}")).andExpect(status().isOk());
        mvc.perform(postAs(ann, "/api/me/applications", "{\"jobId\":\"a\",\"status\":\"Applied\","
                + "\"timeline\":[{\"note\":\"" + hostile + "\"}]}")).andExpect(status().isCreated());
        // A job id with SQL in it never reaches a statement.
        mvc.perform(postAs(ann, "/api/me/saved/x'OR'1'='1")).andExpect(status().isBadRequest());
        mvc.perform(deleteAs(ann, "/api/me/saved/x'OR'1'='1")).andExpect(status().isNotFound());

        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.profile.name").value(hostile))
                .andExpect(jsonPath("$.fitRules.note").value(hostile))
                .andExpect(jsonPath("$.applications[0].timeline[0].note").value(hostile));
        assertThat(jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_name IN ('profiles', 'saved_jobs')", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void deletingTheUserDeletesTheirState() throws Exception {
        Caller ann = caller("ann@example.com");
        mvc.perform(putAs(ann, "/api/me/state/profile", PROFILE)).andExpect(status().isOk());
        mvc.perform(putAs(ann, "/api/me/state/resume", RESUME)).andExpect(status().isOk());
        mvc.perform(putAs(ann, "/api/me/state/fit-rules", "{}")).andExpect(status().isOk());
        mvc.perform(postAs(ann, "/api/me/saved/a")).andExpect(status().isNoContent());
        mvc.perform(postAs(ann, "/api/me/applications", "{\"jobId\":\"a\",\"status\":\"Applied\"}")).andExpect(status().isCreated());

        jdbc.getJdbcTemplate().update("DELETE FROM users");

        for (String table : new String[] {"profiles", "resumes", "fit_rules", "saved_jobs", "applications"}) {
            assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM " + table, Integer.class)).as(table).isZero();
        }
    }
}
