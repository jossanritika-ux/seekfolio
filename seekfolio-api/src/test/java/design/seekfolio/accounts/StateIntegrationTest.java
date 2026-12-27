package design.seekfolio.accounts;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Helpers for tests of {@code /api/me/state} and friends: a signed-in caller that carries its own CSRF header. */
abstract class StateIntegrationTest extends AccountsIntegrationTest {

    /** A signed-in browser: the session cookie and the value for the CSRF header. */
    record Caller(Cookie cookie, String csrf) {
    }

    protected Caller caller(String email) throws Exception {
        Cookie cookie = cookie(signIn(email));
        MvcResult me = mvc.perform(from(get("/api/me")).cookie(cookie)).andReturn();
        return new Caller(cookie, JsonPath.read(me.getResponse().getContentAsString(), "$.csrf"));
    }

    protected MockHttpServletRequestBuilder getAs(Caller caller, String path) {
        return from(get(path)).cookie(caller.cookie());
    }

    protected MockHttpServletRequestBuilder putAs(Caller caller, String path, String body) {
        return from(put(path)).cookie(caller.cookie()).header(CsrfHeaderFilter.HEADER, caller.csrf())
                .contentType("application/json").content(body);
    }

    protected MockHttpServletRequestBuilder postAs(Caller caller, String path, String body) {
        return from(post(path)).cookie(caller.cookie()).header(CsrfHeaderFilter.HEADER, caller.csrf())
                .contentType("application/json").content(body);
    }

    protected MockHttpServletRequestBuilder postAs(Caller caller, String path) {
        return from(post(path)).cookie(caller.cookie()).header(CsrfHeaderFilter.HEADER, caller.csrf());
    }

    protected MockHttpServletRequestBuilder deleteAs(Caller caller, String path) {
        return from(delete(path)).cookie(caller.cookie()).header(CsrfHeaderFilter.HEADER, caller.csrf());
    }

    /** Records the caller's consent for a purpose at the current policy version, as the site does. */
    protected void consent(Caller caller, String purpose) throws Exception {
        mvc.perform(putAs(caller, "/api/me/state/consent/" + purpose, "{\"policyVersion\":\"2026-12-27\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
    }

    /** The id of the application a {@code POST /api/me/applications} answer describes. */
    protected static String idOf(MvcResult created) throws Exception {
        return JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    }
}
