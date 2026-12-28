package design.seekfolio.accounts;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** The Today page's {@code POST /api/jobs/today}, through the real security chain: the same access as the search. */
class JobTodayIT extends AccountsIntegrationTest {

    @Test
    void todayNeedsASessionAndTheCsrfHeaderAndAnswersTopAndPopping() throws Exception {
        String session = signIn("ann@example.com");
        String csrf = new ObjectMapper().readTree(mvc.perform(from(get("/api/me")).cookie(cookie(session)))
                .andReturn().getResponse().getContentAsString()).get("csrf").asText();
        String body = "{\"titles\":[\"Product Designer\"],\"country\":\"US\",\"hidden\":[],"
                + "\"rules\":{\"level\":\"Senior\",\"skills\":[],\"sponsorNeeded\":false,\"hideAgencies\":true}}";

        mvc.perform(from(post("/api/jobs/today")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(from(post("/api/jobs/today")).cookie(cookie(session)).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isForbidden());
        mvc.perform(from(post("/api/jobs/today")).cookie(cookie(session)).header("X-SeekFolio-CSRF", csrf)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.top").isArray())
                .andExpect(jsonPath("$.popping.step").isString())
                .andExpect(jsonPath("$.popping.items").isArray());
        mvc.perform(from(post("/api/jobs/today")).cookie(cookie(session)).header("X-SeekFolio-CSRF", csrf)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"rules\":{\"hideAgencies\":[true]}}"))
                .andExpect(status().isBadRequest());
    }
}
