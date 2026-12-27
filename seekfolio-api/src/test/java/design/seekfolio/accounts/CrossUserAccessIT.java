package design.seekfolio.accounts;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * User B against user A's saved state, over the real chain and database. A request can never name
 * another user, so what B can try is the ids of A's rows: an application id, a saved job id. Each such
 * request answers 404 with the same body as an id that never existed (never 403, so the answer does not
 * say the row exists), and A's data is unchanged afterwards. B's own PUT of a profile or fit rules
 * lands on B's row only.
 */
class CrossUserAccessIT extends StateIntegrationTest {

    private static final String NOT_FOUND = "{\"error\":\"not_found\"}";

    private Caller ann;
    private Caller bob;
    private String annsApplication;

    @BeforeEach
    void annHasState() throws Exception {
        ann = caller("ann@example.com");
        bob = caller("bob@example.com");
        mvc.perform(putAs(ann, "/api/me/state/profile", "{\"name\":\"Ann\",\"title\":\"Designer\"}")).andExpect(status().isOk());
        consent(ann, "resume_storage");
        mvc.perform(putAs(ann, "/api/me/state/resume", "{\"lines\":[\"Ann Lee\"],\"fileName\":\"ann.pdf\"}")).andExpect(status().isOk());
        mvc.perform(putAs(ann, "/api/me/state/fit-rules", "{\"version\":2,\"salaryFloor\":90000}")).andExpect(status().isOk());
        mvc.perform(postAs(ann, "/api/me/saved/gh-figma-1")).andExpect(status().isNoContent());
        annsApplication = idOf(mvc.perform(postAs(ann, "/api/me/applications",
                "{\"jobId\":\"gh-figma-1\",\"status\":\"Applied\",\"timeline\":[{\"event\":\"applied\"}]}")).andReturn());
    }

    private void annIsUnchanged() throws Exception {
        mvc.perform(getAs(ann, "/api/me/state"))
                .andExpect(jsonPath("$.profile.name").value("Ann"))
                .andExpect(jsonPath("$.profile.title").value("Designer"))
                .andExpect(jsonPath("$.resume.lines.length()").value(1))
                .andExpect(jsonPath("$.resume.lines[0]").value("Ann Lee"))
                .andExpect(jsonPath("$.resume.fileName").value("ann.pdf"))
                .andExpect(jsonPath("$.fitRules.version").value(2))
                .andExpect(jsonPath("$.fitRules.salaryFloor").value(90000))
                .andExpect(jsonPath("$.saved.length()").value(1))
                .andExpect(jsonPath("$.saved[0]").value("gh-figma-1"))
                .andExpect(jsonPath("$.applications.length()").value(1))
                .andExpect(jsonPath("$.applications[0].id").value(annsApplication))
                .andExpect(jsonPath("$.applications[0].status").value("Applied"))
                .andExpect(jsonPath("$.applications[0].timeline[0].event").value("applied"));
    }

    @Test
    void bobSeesNothingOfAnnsState() throws Exception {
        mvc.perform(getAs(bob, "/api/me/state"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile").value((Object) null))
                .andExpect(jsonPath("$.resume").value((Object) null))
                .andExpect(jsonPath("$.fitRules").value((Object) null))
                .andExpect(jsonPath("$.saved").isEmpty())
                .andExpect(jsonPath("$.applications").isEmpty())
                .andExpect(jsonPath("$.consents").isEmpty());
    }

    @Test
    void bobCannotOverwriteOrDeleteAnnsResume() throws Exception {
        consent(bob, "resume_storage");
        mvc.perform(putAs(bob, "/api/me/state/resume", "{\"lines\":[\"Bob Roe\"],\"fileName\":\"bob.pdf\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lines[0]").value("Bob Roe"));
        annIsUnchanged();

        mvc.perform(deleteAs(bob, "/api/me/state/resume")).andExpect(status().isNoContent());
        annIsUnchanged();
        mvc.perform(getAs(bob, "/api/me/state")).andExpect(jsonPath("$.resume").value((Object) null));
    }

    @Test
    void bobsConsentIsNotAnnsAndHisWithdrawalLeavesHerResumeAlone() throws Exception {
        mvc.perform(putAs(bob, "/api/me/state/resume", "{\"lines\":[\"Bob Roe\"],\"fileName\":\"bob.pdf\"}"))
                .andExpect(status().isForbidden());
        consent(bob, "resume_storage");
        mvc.perform(deleteAs(bob, "/api/me/state/consent/resume_storage")).andExpect(status().isNoContent());

        annIsUnchanged();
        mvc.perform(getAs(ann, "/api/me/state")).andExpect(jsonPath("$.consents.resume_storage.withdrawnAt").value((Object) null));
        mvc.perform(getAs(bob, "/api/me/state")).andExpect(jsonPath("$.consents.resume_storage.withdrawnAt").isNotEmpty());
    }

    @Test
    void bobCannotChangeAnnsApplication() throws Exception {
        mvc.perform(putAs(bob, "/api/me/applications/" + annsApplication,
                        "{\"status\":\"Rejected\",\"timeline\":[{\"event\":\"hijacked\"}]}"))
                .andExpect(status().isNotFound()).andExpect(content().json(NOT_FOUND, true));

        annIsUnchanged();
    }

    @Test
    void bobCannotDeleteAnnsApplication() throws Exception {
        mvc.perform(deleteAs(bob, "/api/me/applications/" + annsApplication))
                .andExpect(status().isNotFound()).andExpect(content().json(NOT_FOUND, true));

        annIsUnchanged();
    }

    @Test
    void bobCannotDeleteAnnsSavedJob() throws Exception {
        mvc.perform(deleteAs(bob, "/api/me/saved/gh-figma-1"))
                .andExpect(status().isNotFound()).andExpect(content().json(NOT_FOUND, true));

        annIsUnchanged();
    }

    @Test
    void theAnswerForAnnsRowIsTheAnswerForARowThatNeverExisted() throws Exception {
        String never = "00000000-0000-4000-8000-000000000000";

        var annsRow = mvc.perform(deleteAs(bob, "/api/me/applications/" + annsApplication)).andReturn().getResponse();
        var noRow = mvc.perform(deleteAs(bob, "/api/me/applications/" + never)).andReturn().getResponse();
        assertThat(annsRow.getStatus()).isEqualTo(noRow.getStatus()).isEqualTo(404);
        assertThat(annsRow.getContentAsString()).isEqualTo(noRow.getContentAsString());
        assertThat(annsRow.getHeaderNames()).containsExactlyInAnyOrderElementsOf(noRow.getHeaderNames());

        var annsPut = mvc.perform(putAs(bob, "/api/me/applications/" + annsApplication, "{\"status\":\"Offer\"}"))
                .andReturn().getResponse();
        var noPut = mvc.perform(putAs(bob, "/api/me/applications/" + never, "{\"status\":\"Offer\"}")).andReturn().getResponse();
        assertThat(annsPut.getStatus()).isEqualTo(noPut.getStatus()).isEqualTo(404);
        assertThat(annsPut.getContentAsString()).isEqualTo(noPut.getContentAsString());

        var annsJob = mvc.perform(deleteAs(bob, "/api/me/saved/gh-figma-1")).andReturn().getResponse();
        var noJob = mvc.perform(deleteAs(bob, "/api/me/saved/never-saved")).andReturn().getResponse();
        assertThat(annsJob.getStatus()).isEqualTo(noJob.getStatus()).isEqualTo(404);
        assertThat(annsJob.getContentAsString()).isEqualTo(noJob.getContentAsString());
    }

    @Test
    void bobsOwnWritesLandOnBobsRowsOnly() throws Exception {
        mvc.perform(putAs(bob, "/api/me/state/profile", "{\"name\":\"Bob\"}")).andExpect(status().isOk());
        mvc.perform(putAs(bob, "/api/me/state/fit-rules", "{\"salaryFloor\":1}")).andExpect(status().isOk());
        mvc.perform(postAs(bob, "/api/me/saved/gh-figma-1")).andExpect(status().isNoContent());
        mvc.perform(postAs(bob, "/api/me/applications", "{\"jobId\":\"gh-figma-1\",\"status\":\"Offer\"}")).andExpect(status().isCreated());

        annIsUnchanged();
        mvc.perform(getAs(bob, "/api/me/state"))
                .andExpect(jsonPath("$.profile.name").value("Bob"))
                .andExpect(jsonPath("$.applications.length()").value(1))
                .andExpect(jsonPath("$.applications[0].status").value("Offer"));
        // Bob unsaving the same job id removes his own row, not Ann's.
        mvc.perform(deleteAs(bob, "/api/me/saved/gh-figma-1")).andExpect(status().isNoContent());
        annIsUnchanged();
    }

    @Test
    void theLimitsAreCountedPerUser() throws Exception {
        java.util.UUID ann = jdbc.getJdbcTemplate().queryForObject("SELECT id FROM users WHERE email = 'ann@example.com'", java.util.UUID.class);
        jdbc.getJdbcTemplate().update("INSERT INTO saved_jobs (user_id, job_id, saved_at) "
                + "SELECT ?, 'job-' || g, now() FROM generate_series(1, 499) g", ann);

        // Ann has 500 now (one from the setup); Bob is not held back by it.
        mvc.perform(postAs(bob, "/api/me/saved/bobs-first")).andExpect(status().isNoContent());
    }
}
