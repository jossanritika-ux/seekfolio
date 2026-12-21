package design.seekfolio.accounts;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import design.seekfolio.ingest.CrawlRequestWorker;
import design.seekfolio.ingest.CrawlWorkerRunner;
import design.seekfolio.ingest.EmergencyFetcher;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.shared.EmergencyFetch;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The serving application (the default mode) over a real database: a user who asks for an emergency crawl
 * only gets a row in the queue. There is no worker, no fetcher and no code path that reaches a job board, and
 * the polite client, which every request to a board must go through, is never asked for anything.
 */
class ServeModeNeverCrawlsIT extends StateIntegrationTest {

    private static final String RULES = "{\"titles\":{\"Product Designer\":true},\"country\":\"US\",\"region\":\"\","
            + "\"city\":\"\",\"salary\":\"\",\"level\":\"\",\"confirmed\":true}";

    /** Every request that would have left the machine. */
    static final List<String> ASKED = new CopyOnWriteArrayList<>();

    @TestConfiguration
    static class Recording {
        @Bean
        @Primary
        PoliteHttpClient recordingHttpClient() {
            return new PoliteHttpClient() {
                @Override
                public Reply get(String url, ResponseKind kind) {
                    ASKED.add(url);
                    throw new IllegalStateException("serve mode asked for " + url);
                }

                @Override
                public Reply post(String url, String jsonBody, ResponseKind kind) {
                    ASKED.add(url);
                    throw new IllegalStateException("serve mode asked for " + url);
                }
            };
        }
    }

    @Autowired
    private ApplicationContext context;

    @Test
    void theServeContextHasNoWorkerRunnerOrFetcher() {
        assertThat(context.getBeansOfType(CrawlRequestWorker.class)).isEmpty();
        assertThat(context.getBeansOfType(CrawlWorkerRunner.class)).isEmpty();
        assertThat(context.getBeansOfType(EmergencyFetcher.class)).isEmpty();
        assertThat(context.getBeansOfType(EmergencyFetch.class)).isEmpty();
    }

    @Test
    void savingConfirmedRulesQueuesARequestAndNothingFetchesABoard() throws Exception {
        ASKED.clear();
        Caller ann = caller("ann@example.com");

        mvc.perform(putAs(ann, "/api/me/state/fit-rules", RULES)).andExpect(status().isOk());
        mvc.perform(getAs(ann, "/api/me/crawl-status")).andExpect(status().isOk());
        Thread.sleep(1500);

        assertThat(jdbc.getJdbcTemplate().queryForList("SELECT status FROM crawl_request", String.class))
                .as("queued, and nothing picks it up").containsExactly("QUEUED");
        assertThat(new ArrayList<>(ASKED)).as("no request to any job board").isEmpty();
        assertThat(jdbc.getJdbcTemplate().queryForObject("SELECT count(*) FROM crawl_request_board", Integer.class)).isZero();
    }
}
