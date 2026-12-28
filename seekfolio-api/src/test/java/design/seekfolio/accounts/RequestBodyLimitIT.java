package design.seekfolio.accounts;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The request body cap over the real chain. {@code POST /api/jobs/search} and {@code POST /api/jobs/today}
 * bind their body with Jackson, whose document limit is sized for a job board's posting list (40 MB, with
 * 5 MB strings) — far more than the container's 300 MB heap can take from one caller, and the handler's own
 * limits and request budget all run after the parse. A body over the cap is refused first, with the API's
 * fixed error shape, and everything inside the cap works exactly as before.
 */
class RequestBodyLimitIT extends AccountsIntegrationTest {

    private static final String TOO_LARGE = "{\"error\":\"too_large\"}";
    private static final String SEARCH = "{\"titles\":[],\"sort\":\"fit\",\"page\":1,\"rules\":{\"level\":\"Senior\",\"skills\":[],\"sponsorNeeded\":false}}";

    /** A well-formed search whose `hidden` list alone is bigger than the cap; valid JSON, simply too much of it. */
    private static String oversizedSearch() {
        StringBuilder body = new StringBuilder("{\"sort\":\"fit\",\"hidden\":[");
        for (int i = 0; i < 20_000; i++) {
            body.append(i == 0 ? "" : ",").append('"').append("gh-figma-").append(i).append('"');
        }
        return body.append("]}").toString();
    }

    private String csrfOf(Cookie session) throws Exception {
        return JsonPath.read(mvc.perform(from(get("/api/me")).cookie(session)).andReturn()
                .getResponse().getContentAsString(), "$.csrf");
    }

    @Test
    void anOversizedSearchIsRefusedAndAnOrdinaryOneIsNot() throws Exception {
        Cookie session = cookie(signIn("ann@example.com"));
        String csrf = csrfOf(session);

        mvc.perform(from(post("/api/jobs/search")).cookie(session).header(CsrfHeaderFilter.HEADER, csrf)
                        .contentType(MediaType.APPLICATION_JSON).content(oversizedSearch()))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(content().json(TOO_LARGE, true));
        mvc.perform(from(post("/api/jobs/search")).cookie(session).header(CsrfHeaderFilter.HEADER, csrf)
                        .contentType(MediaType.APPLICATION_JSON).content(SEARCH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobs").isArray());
    }

    /** The other endpoint that binds the same query object, which the review did not name. */
    @Test
    void theTodayEndpointIsCappedTheSameWay() throws Exception {
        Cookie session = cookie(signIn("bea@example.com"));
        String csrf = csrfOf(session);

        mvc.perform(from(post("/api/jobs/today")).cookie(session).header(CsrfHeaderFilter.HEADER, csrf)
                        .contentType(MediaType.APPLICATION_JSON).content(oversizedSearch()))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(content().json(TOO_LARGE, true));
        mvc.perform(from(post("/api/jobs/today")).cookie(session).header(CsrfHeaderFilter.HEADER, csrf)
                        .contentType(MediaType.APPLICATION_JSON).content(SEARCH))
                .andExpect(status().isOk());
    }

    /**
     * The cap runs before the session is looked for, so an anonymous caller cannot make the server hold a
     * large body either. 413 rather than 401 is the point: nothing of the body was read.
     */
    @Test
    void anAnonymousOversizedBodyIsRefusedBeforeTheSessionCheck() throws Exception {
        mvc.perform(from(post("/api/jobs/search")).contentType(MediaType.APPLICATION_JSON).content(oversizedSearch()))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(content().json(TOO_LARGE, true));
        mvc.perform(from(post("/api/auth/email")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + "a".repeat(100_000) + "@example.com\"}"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(content().json(TOO_LARGE, true));
    }

    /** Sign-in and the stored state are untouched: the one that was already capped keeps its own answer. */
    @Test
    void theAuthEndpointsAndTheStateLimitStillWork() throws Exception {
        Cookie session = cookie(signIn("cleo@example.com"));
        String csrf = csrfOf(session);

        mvc.perform(from(put("/api/me/state/profile")).cookie(session).header(CsrfHeaderFilter.HEADER, csrf)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Cleo Ray\"}"))
                .andExpect(status().isOk());
        // 64 KB of profile: the filter's cap and StateValidator's are the same number, and the answer is the same too.
        mvc.perform(from(put("/api/me/state/profile")).cookie(session).header(CsrfHeaderFilter.HEADER, csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + "a".repeat(70 * 1024) + "\"}"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(content().json(TOO_LARGE, true));
        mvc.perform(from(post("/api/auth/logout")).cookie(session).header(CsrfHeaderFilter.HEADER, csrf))
                .andExpect(status().isNoContent());
    }
}
