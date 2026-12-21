package design.seekfolio.accounts;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code GET /api/me/crawl-status} over the real application and database: the caller's own request only. */
class CrawlStatusApiIT extends StateIntegrationTest {

    private UUID idOf(String email) {
        return jdbc.getJdbcTemplate().queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private UUID request(UUID user, String status, int planned, int done) {
        UUID id = UUID.randomUUID();
        jdbc.getJdbcTemplate().update("INSERT INTO crawl_request (id, user_id, titles, places, fingerprint, status, "
                + "boards_planned, boards_done, created_at) VALUES (?, ?, '[\"Product Designer\"]', '[]', ?, ?, ?, ?, now())",
                id, user, "f-" + id, status, planned, done);
        return id;
    }

    private void board(UUID request, String id, String company, String logo, boolean ok, boolean skipped, int jobs) {
        jdbc.getJdbcTemplate().update("INSERT INTO crawl_request_board (request_id, board_id, company, logo_domain, ok, "
                + "skipped, jobs_found, finished_at) VALUES (?, ?, ?, ?, ?, ?, ?, now())", request, id, company, logo, ok,
                skipped, jobs);
    }

    @Test
    void anonymousIsRefused() throws Exception {
        mvc.perform(from(get("/api/me/crawl-status"))).andExpect(status().isUnauthorized());
    }

    @Test
    void aUserWithNoRequestGetsNone() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(getAs(ann, "/api/me/crawl-status")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.status").value("NONE"))
                .andExpect(jsonPath("$.boards").doesNotExist());
    }

    @Test
    void theStateTheCountsAndTheBoardsThatWereRead() throws Exception {
        Caller ann = caller("ann@example.com");
        UUID id = request(idOf("ann@example.com"), "RUNNING", 5, 3);
        board(id, "greenhouse:acme", "Acme", "acme.com", true, false, 7);
        board(id, "greenhouse:beta", "Beta", null, false, false, 0);
        board(id, "greenhouse:gamma", "Gamma", null, false, true, 0);

        mvc.perform(getAs(ann, "/api/me/crawl-status")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.boardsPlanned").value(5))
                .andExpect(jsonPath("$.boardsDone").value(3))
                .andExpect(jsonPath("$.boards.length()").value(1))
                .andExpect(jsonPath("$.boards[0].company").value("Acme"))
                .andExpect(jsonPath("$.boards[0].logoDomain").value("acme.com"))
                .andExpect(jsonPath("$.boards[0].jobsFound").value(7));
    }

    @Test
    void theLatestRequestIsTheOneShown() throws Exception {
        Caller ann = caller("ann@example.com");
        UUID user = idOf("ann@example.com");
        UUID old = request(user, "DONE", 2, 2);
        jdbc.getJdbcTemplate().update("UPDATE crawl_request SET created_at = now() - interval '2 days', finished_at = now() - interval '2 days' WHERE id = ?", old);
        request(user, "QUEUED", 0, 0);

        mvc.perform(getAs(ann, "/api/me/crawl-status")).andExpect(jsonPath("$.status").value("QUEUED"));
    }

    @Test
    void aUserNeverSeesAnotherUsersRequest() throws Exception {
        Caller ann = caller("ann@example.com");
        Caller bob = caller("bob@example.com");
        UUID id = request(idOf("bob@example.com"), "DONE", 1, 1);
        board(id, "greenhouse:acme", "Bobs Secret Board", "secret.example", true, false, 9);

        String annsView = mvc.perform(getAs(ann, "/api/me/crawl-status")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NONE")).andReturn().getResponse().getContentAsString();
        assertThat(annsView).doesNotContain("Secret");
        mvc.perform(getAs(bob, "/api/me/crawl-status")).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.boards[0].company").value("Bobs Secret Board"));
    }

    @Test
    void aQueryParameterCannotNameAnotherUser() throws Exception {
        Caller ann = caller("ann@example.com");
        Caller bob = caller("bob@example.com");
        request(idOf("bob@example.com"), "DONE", 1, 1);

        mvc.perform(getAs(ann, "/api/me/crawl-status").param("userId", idOf("bob@example.com").toString()))
                .andExpect(jsonPath("$.status").value("NONE"));
    }
}
