package design.seekfolio.accounts;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import design.seekfolio.shared.CrawlCompleted;
import design.seekfolio.shared.CrawlEvents;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Deleting an account, exporting its data and purging it for good, over the real application and database. */
class AccountLifecycleIT extends StateIntegrationTest {

    /** Every table that holds something of one user; the purge must leave none of it. */
    private static final List<String> USER_TABLES = List.of("user_identities", "sessions", "profiles", "resumes", "fit_rules",
            "saved_jobs", "applications", "saved_searches", "alert_log", "consents");

    /** What a browser puts in its User-Agent header, which the sign-in keeps with the session. */
    private static final String BROWSER = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) ExampleBrowser/1.0";

    @Autowired
    private AccountPurgeService purge;

    @Autowired
    private CrawlEvents events;

    /** Fills every table for the caller's user and returns the user's id. */
    private UUID fill(Caller caller, String email, String tag) throws Exception {
        mvc.perform(putAs(caller, "/api/me/state/profile", "{\"name\":\"" + tag + "\"}")).andExpect(status().isOk());
        consent(caller, "terms");
        consent(caller, "resume_storage");
        mvc.perform(putAs(caller, "/api/me/state/resume", "{\"lines\":[\"" + tag + " line\"],\"fileName\":\"" + tag + ".pdf\"}")).andExpect(status().isOk());
        mvc.perform(putAs(caller, "/api/me/state/fit-rules", "{\"version\":2,\"titles\":[\"" + tag + "\"]}")).andExpect(status().isOk());
        mvc.perform(postAs(caller, "/api/me/saved/job-" + tag)).andExpect(status().isNoContent());
        mvc.perform(postAs(caller, "/api/me/applications", "{\"jobId\":\"job-" + tag + "\",\"status\":\"Applied\"}")).andExpect(status().isCreated());
        mvc.perform(postAs(caller, "/api/me/searches", "{\"name\":\"" + tag + " search\",\"filters\":{\"titles\":[\"" + tag + "\"]}}"))
                .andExpect(status().isCreated());
        mvc.perform(putAs(caller, "/api/me/alerts", "{\"frequency\":\"WEEKLY\"}")).andExpect(status().isOk());
        UUID id = jdbc.getJdbcTemplate().queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        jdbc.getJdbcTemplate().update("INSERT INTO alert_log (user_id, job_id, sent_at) VALUES (?, ?, ?)",
                id, "job-" + tag, Timestamp.from(clock.instant()));
        return id;
    }

    /** Signs in as {@code email} from a browser that names itself, which {@link #caller} leaves unset. */
    private Caller callerFrom(String email, String userAgent) throws Exception {
        askForLink(email);
        // The session is made by the confirm page's POST, so that is the request whose browser is recorded.
        MvcResult signedIn = mvc.perform(from(post("/api/auth/email/verify"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("token", lastToken())
                .header(HttpHeaders.USER_AGENT, userAgent)).andReturn();
        Cookie cookie = cookie(sessionCookieOf(signedIn));
        MvcResult me = mvc.perform(from(get("/api/me")).cookie(cookie)).andReturn();
        return new Caller(cookie, JsonPath.read(me.getResponse().getContentAsString(), "$.csrf"));
    }

    private int count(String table, UUID user) {
        return jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM " + table + " WHERE user_id = ?", Integer.class, user);
    }

    @Test
    void deletingEndsTheSessionAtOnceAndNeedsTheCsrfHeader() throws Exception {
        Caller ann = caller("ann@example.com");

        mvc.perform(from(delete("/api/me")).cookie(ann.cookie())).andExpect(status().isForbidden());
        mvc.perform(getAs(ann, "/api/me")).andExpect(status().isOk());
        mvc.perform(from(delete("/api/me"))).andExpect(status().isUnauthorized());

        MvcResult deleted = mvc.perform(deleteAs(ann, "/api/me")).andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", "no-store")).andReturn();

        assertThat(deleted.getResponse().getHeaders("Set-Cookie")).anyMatch(c -> c.startsWith(COOKIE_NAME + "=") && c.contains("Max-Age=0"));
        mvc.perform(getAs(ann, "/api/me")).andExpect(status().isUnauthorized());
        mvc.perform(getAs(ann, "/api/me/state")).andExpect(status().isUnauthorized());
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT deleted_at IS NOT NULL FROM users WHERE email = 'ann@example.com'", Boolean.class)).isTrue();
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM sessions", Integer.class)).isZero();
    }

    @Test
    void deletingRevokesEverySessionOfTheUser() throws Exception {
        Caller laptop = caller("ann@example.com");
        Caller phone = caller("ann@example.com");

        mvc.perform(deleteAs(laptop, "/api/me")).andExpect(status().isNoContent());

        mvc.perform(getAs(phone, "/api/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void theExportHoldsExactlyTheCallersOwnDataAndNoHashes() throws Exception {
        Caller ann = caller("ann@example.com");
        Caller bob = caller("bob@example.com");
        fill(ann, "ann@example.com", "annsecret");
        fill(bob, "bob@example.com", "bobsecret");

        MvcResult export = mvc.perform(getAs(ann, "/api/me/export")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.account.email").value("ann@example.com"))
                .andExpect(jsonPath("$.account.alertFrequency").value("WEEKLY"))
                .andExpect(jsonPath("$.account.alertConsentAt").isNotEmpty())
                .andExpect(jsonPath("$.account.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.profile.name").value("annsecret"))
                .andExpect(jsonPath("$.resume.lines[0]").value("annsecret line"))
                .andExpect(jsonPath("$.resume.fileName").value("annsecret.pdf"))
                .andExpect(jsonPath("$.fitRules.titles[0]").value("annsecret"))
                .andExpect(jsonPath("$.consents.terms.policyVersion").value("2026-12-27"))
                .andExpect(jsonPath("$.consents.resume_storage.withdrawnAt").value((Object) null))
                .andExpect(jsonPath("$.saved.length()").value(1))
                .andExpect(jsonPath("$.saved[0]").value("job-annsecret"))
                .andExpect(jsonPath("$.applications.length()").value(1))
                .andExpect(jsonPath("$.searches.length()").value(1))
                .andExpect(jsonPath("$.searches[0].name").value("annsecret search"))
                .andExpect(jsonPath("$.alertedJobs[0]").value("job-annsecret"))
                .andExpect(jsonPath("$.sessions.length()").value(1))
                .andReturn();

        String body = export.getResponse().getContentAsString();
        assertThat(body).doesNotContain("bob");
        assertThat(body.toLowerCase()).doesNotContain("hash").doesNotContain(ann.cookie().getValue().toLowerCase())
                .doesNotContain(ann.csrf().toLowerCase());
        mvc.perform(from(get("/api/me/export"))).andExpect(status().isUnauthorized());
    }

    @Test
    void theExportListsTheCallersSignedInDevicesWithoutTheSessionHash() throws Exception {
        Caller ann = callerFrom("ann@example.com", BROWSER);

        MvcResult export = mvc.perform(getAs(ann, "/api/me/export")).andExpect(status().isOk())
                .andExpect(jsonPath("$.sessions.length()").value(1))
                .andExpect(jsonPath("$.sessions[0].userAgent").value(BROWSER))
                .andExpect(jsonPath("$.sessions[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.sessions[0].lastUsedAt").isNotEmpty())
                .andExpect(jsonPath("$.sessions[0].expiresAt").isNotEmpty())
                .andReturn();

        byte[] stored = jdbc.getJdbcTemplate().queryForObject("SELECT id_hash FROM sessions", byte[].class);
        String body = export.getResponse().getContentAsString();
        assertThat(body).doesNotContain("idHash", "id_hash",
                HexFormat.of().formatHex(stored), HexFormat.of().withUpperCase().formatHex(stored),
                Base64.getEncoder().encodeToString(stored),
                Base64.getUrlEncoder().withoutPadding().encodeToString(stored));
    }

    @Test
    void theExportOfADeletedUserIsRefused() throws Exception {
        Caller ann = caller("ann@example.com");
        mvc.perform(deleteAs(ann, "/api/me")).andExpect(status().isNoContent());

        mvc.perform(getAs(ann, "/api/me/export")).andExpect(status().isUnauthorized());
    }

    @Test
    void signingInAsADeletedAddressIsRefusedLikeAnyOtherBadLinkUntilItIsPurged() throws Exception {
        Caller ann = caller("ann@example.com");
        UUID oldId = fill(ann, "ann@example.com", "ann");
        mvc.perform(deleteAs(ann, "/api/me")).andExpect(status().isNoContent());

        MvcResult bogus = verify("A".repeat(43));
        MvcResult asked = askForLink("ann@example.com");
        MvcResult refused = verify(lastToken());

        assertThat(asked.getResponse().getStatus()).isEqualTo(202);
        assertThat(refused.getResponse().getStatus()).isEqualTo(bogus.getResponse().getStatus());
        assertThat(refused.getResponse().getHeader("Location")).isEqualTo(bogus.getResponse().getHeader("Location"));
        assertThat(sessionCookieOf(refused)).isNull();

        clock.advance(Duration.ofDays(8));
        assertThat(purge.purgeDueBefore(clock.instant())).isEqualTo(1);

        Caller again = caller("ann@example.com");
        mvc.perform(getAs(again, "/api/me")).andExpect(jsonPath("$.id").value(not(oldId.toString())));
        mvc.perform(getAs(again, "/api/me/export")).andExpect(jsonPath("$.profile").value((Object) null))
                .andExpect(jsonPath("$.saved").isEmpty()).andExpect(jsonPath("$.searches").isEmpty());
    }

    @Test
    void thePurgeRemovesEveryRowOfADeletedUserOnceTheGracePeriodIsOverAndNothingOfAnyoneElse() throws Exception {
        Caller ann = caller("ann@example.com");
        Caller bob = caller("bob@example.com");
        UUID annId = fill(ann, "ann@example.com", "ann");
        UUID bobId = fill(bob, "bob@example.com", "bob");
        for (String table : USER_TABLES) {
            assertThat(count(table, annId)).as("ann has rows in " + table).isPositive();
        }
        mvc.perform(deleteAs(ann, "/api/me")).andExpect(status().isNoContent());
        // A link asked for ann's address and never used, and a session that survived (as after a crash mid-delete).
        askForLink("ann@example.com");
        jdbc.getJdbcTemplate().update("INSERT INTO sessions (id_hash, user_id, expires_at) VALUES (?, ?, ?)",
                new byte[32], annId, Timestamp.from(clock.instant().plus(Duration.ofDays(30))));

        clock.advance(Duration.ofDays(6));
        assertThat(purge.purgeDueBefore(clock.instant())).as("still within the grace period").isZero();
        assertThat(count("profiles", annId)).isEqualTo(1);

        clock.advance(Duration.ofDays(2));
        assertThat(purge.purgeDueBefore(clock.instant())).isEqualTo(1);

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM users WHERE id = ?", Integer.class, annId)).isZero();
        for (String table : USER_TABLES) {
            assertThat(count(table, annId)).as("ann's rows in " + table).isZero();
        }
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM login_tokens WHERE email = 'ann@example.com'", Integer.class)).isZero();
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM users WHERE id = ?", Integer.class, bobId)).isEqualTo(1);
        for (String table : USER_TABLES) {
            assertThat(count(table, bobId)).as("bob's rows in " + table).isPositive();
        }
        assertThat(purge.purgeDueBefore(clock.instant())).as("nothing left to purge").isZero();
    }

    @Test
    void aLiveAccountIsNeverPurged() throws Exception {
        Caller ann = caller("ann@example.com");
        fill(ann, "ann@example.com", "ann");

        clock.advance(Duration.ofDays(400));

        assertThat(purge.purgeDueBefore(clock.instant())).isZero();
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM users", Integer.class)).isEqualTo(1);
    }

    @Test
    void aCrawlThatEndsRunsThePurgeAndAFailingPurgeNeverFailsTheCrawl() throws Exception {
        Caller ann = caller("ann@example.com");
        fill(ann, "ann@example.com", "ann");
        mvc.perform(deleteAs(ann, "/api/me")).andExpect(status().isNoContent());
        clock.advance(Duration.ofDays(8));

        events.publish(new CrawlCompleted(clock.instant(), false));

        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM users", Integer.class)).isZero();
        // A purge that throws is contained by the event bus; publish returns normally.
        events.publish(new CrawlCompleted(null, true));
    }
}
