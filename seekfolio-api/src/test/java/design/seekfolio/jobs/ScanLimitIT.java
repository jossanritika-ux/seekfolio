package design.seekfolio.jobs;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The ceiling on the two reads that walk every open posting, against a real PostgreSQL: one permit for
 * both of them together, a wait that ends in a degraded answer rather than a queue, a statement timeout
 * PostgreSQL enforces, and a reset that leaves it off every other statement. The limit is set to one here
 * so a second scan is certain to find none free.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "seekfolio.scans.permits=1",
        "seekfolio.scans.max-wait=PT0.5S",
        "seekfolio.scans.statement-timeout=PT1S"
})
class ScanLimitIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @Autowired
    private JobRepository repository;

    @Autowired
    private JdbcCustomSkillIndex index;

    @Autowired
    private JdbcPostingKeywordStore store;

    @Autowired
    private ScanLimiter limiter;

    private ExecutorService pool;

    @BeforeEach
    void seed() {
        jdbc.getJdbcTemplate().update("DELETE FROM job");
        repository.upsertAll(List.of(
                Job.of("gh-acme-kotlin", "greenhouse:acme", "kotlin", "Acme", "Kotlin Developer", "Remote", "remote",
                        false, null, T0, PostedPrecision.TIMESTAMP, "https://example.com/kotlin",
                        "Android apps in Kotlin.", null, T0, T0, T0, null)));
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stop() {
        pool.shutdownNow();
    }

    /**
     * Takes the one permit and holds it until {@code release} counts down, so the test can watch what a
     * second scan does while none is free. The sleep is in Java, not SQL, so the statement timeout has
     * nothing to cancel.
     */
    private Future<?> holdThePermit(CountDownLatch held, CountDownLatch release) {
        return pool.submit(() -> limiter.scan(ScanLimiter.KEYWORDS, template -> {
            held.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
    }

    @Test
    void aSecondScanWaitsAndThenDegradesRatherThanFailing() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdThePermit(held, release);
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
        long before = limiter.rejectedCount();

        long started = System.nanoTime();
        // Both lookups share the one permit, so both degrade: keywords by raising, which KeywordService
        // answers with "not available yet", and a custom skill by the null that already means "not stated".
        assertThatThrownBy(() -> store.documentFrequencies(List.of("kotlin")))
                .isInstanceOf(ScanUnavailableException.class);
        // A skill no other test asks for, so this is a real lookup and not a kept answer; null is "not
        // stated", which is distinct from the empty set a lookup that did run would have given.
        assertThat(index.idsMentioning("scala")).as("not stated, not an error").isNull();
        long waitedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(waitedMs).as("it waited for a permit before giving up").isGreaterThanOrEqualTo(500);
        assertThat(limiter.rejectedCount()).isEqualTo(before + 2);
        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
    }

    @Test
    void thePermitComesBackAfterwardsSoTheNextScanRuns() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdThePermit(held, release);
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
        release.countDown();
        holder.get(10, TimeUnit.SECONDS);

        // "android" rather than "kotlin": a term of its own, so this is a query and not a kept answer.
        assertThat(index.idsMentioning("android")).containsExactly("gh-acme-kotlin");
        assertThat(store.documentFrequencies(List.of("kotlin")).open()).isEqualTo(1);
    }

    @Test
    void aCachedAnswerNeverTakesThePermit() throws Exception {
        assertThat(index.idsMentioning("kotlin")).containsExactly("gh-acme-kotlin");
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdThePermit(held, release);
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
        long before = limiter.rejectedCount();

        // Answered from the kept entry while the only permit is held: it never asks for one, so it is
        // neither delayed nor degraded.
        long started = System.nanoTime();
        assertThat(index.idsMentioning("Kotlin")).containsExactly("gh-acme-kotlin");
        long tookMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(tookMs).as("no wait at all").isLessThan(400);
        assertThat(limiter.rejectedCount()).isEqualTo(before);
        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
    }

    @Test
    void aQueryThatRunsPastTheStatementTimeoutIsCancelledAndDegrades() {
        long before = limiter.cancelledCount();

        assertThatThrownBy(() -> limiter.scan(ScanLimiter.KEYWORDS,
                template -> template.getJdbcOperations().queryForObject("SELECT pg_sleep(10)", String.class)))
                .isInstanceOf(ScanUnavailableException.class)
                .hasMessageContaining("cancelled");

        assertThat(limiter.cancelledCount()).isEqualTo(before + 1);
    }

    @Test
    void theStatementTimeoutIsSetForTheScanOnlyAndResetAfterIt() {
        String before = jdbc.getJdbcTemplate().queryForObject("SHOW statement_timeout", String.class);

        String duringTheScan = limiter.scan(ScanLimiter.KEYWORDS,
                template -> template.getJdbcOperations().queryForObject("SHOW statement_timeout", String.class));

        assertThat(duringTheScan).as("PostgreSQL's own cap, for this statement").isEqualTo("1s");
        assertThat(jdbc.getJdbcTemplate().queryForObject("SHOW statement_timeout", String.class))
                .as("the connection goes back to the pool as it came").isEqualTo(before);
    }

    @Test
    void anOrdinaryFailureIsNotMistakenForATimeout() {
        assertThatThrownBy(() -> limiter.scan(ScanLimiter.CUSTOM_SKILLS,
                template -> template.getJdbcOperations().queryForObject("SELECT * FROM no_such_table", String.class)))
                .as("a real error still surfaces as itself, so it is not quietly degraded")
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
}
