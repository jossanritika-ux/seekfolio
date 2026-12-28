package design.seekfolio.accounts;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** The Jobs page's search and place choices, through the real security chain. */
class JobSearchIT extends AccountsIntegrationTest {

    @Test
    void searchAndPlacesNeedASessionAndTheSearchNeedsTheCsrfHeader() throws Exception {
        String session = signIn("ann@example.com");
        String csrf = new ObjectMapper().readTree(mvc.perform(from(get("/api/me")).cookie(cookie(session)))
                .andReturn().getResponse().getContentAsString()).get("csrf").asText();
        String body = "{\"titles\":[],\"sort\":\"fit\",\"page\":1,\"rules\":{\"level\":\"Senior\",\"skills\":[],\"sponsorNeeded\":false}}";

        mvc.perform(from(post("/api/jobs/search")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(from(post("/api/jobs/search")).cookie(cookie(session)).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isForbidden());
        mvc.perform(from(post("/api/jobs/search")).cookie(cookie(session)).header("X-SeekFolio-CSRF", csrf)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").isNumber())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.jobs").isArray());
        mvc.perform(from(get("/api/jobs/places")).cookie(cookie(session)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.places").isArray());
    }

    @Test
    void moreThanFiveMustHaveSkillsOrALongOneIsA400() throws Exception {
        String session = signIn("bea@example.com");
        String csrf = new ObjectMapper().readTree(mvc.perform(from(get("/api/me")).cookie(cookie(session)))
                .andReturn().getResponse().getContentAsString()).get("csrf").asText();
        String six = "{\"sort\":\"newest\",\"rules\":{\"skills\":[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\"]}}";
        String longOne = "{\"sort\":\"fit\",\"rules\":{\"skills\":[\"" + "x".repeat(61) + "\"]}}";
        String five = "{\"sort\":\"fit\",\"rules\":{\"skills\":[\"R\",\"C++\",\"Node.js\",\"100%\",\"a_b\"]}}";

        for (String body : new String[] {six, longOne}) {
            mvc.perform(from(post("/api/jobs/search")).cookie(cookie(session)).header("X-SeekFolio-CSRF", csrf)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        mvc.perform(from(post("/api/jobs/search")).cookie(cookie(session)).header("X-SeekFolio-CSRF", csrf)
                .contentType(MediaType.APPLICATION_JSON).content(five)).andExpect(status().isOk());
    }

    @Test
    void theDealBreakerFlagsAreBooleansAndOptional() throws Exception {
        String session = signIn("cy@example.com");
        String csrf = new ObjectMapper().readTree(mvc.perform(from(get("/api/me")).cookie(cookie(session)))
                .andReturn().getResponse().getContentAsString()).get("csrf").asText();
        String flags = "{\"sort\":\"fit\",\"rules\":{\"skills\":[],\"hideOnsite\":true,\"hideNoSalary\":true,\"hideAgencies\":false}}";
        String notABoolean = "{\"sort\":\"fit\",\"rules\":{\"skills\":[],\"hideAgencies\":[true]}}";

        mvc.perform(from(post("/api/jobs/search")).cookie(cookie(session)).header("X-SeekFolio-CSRF", csrf)
                        .contentType(MediaType.APPLICATION_JSON).content(flags))
                .andExpect(status().isOk()).andExpect(jsonPath("$.jobs").isArray());
        mvc.perform(from(post("/api/jobs/search")).cookie(cookie(session)).header("X-SeekFolio-CSRF", csrf)
                .contentType(MediaType.APPLICATION_JSON).content(notABoolean)).andExpect(status().isBadRequest());
    }
}
