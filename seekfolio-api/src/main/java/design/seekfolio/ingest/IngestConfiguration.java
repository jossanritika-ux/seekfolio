package design.seekfolio.ingest;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import design.seekfolio.ingest.adapters.AshbyAdapter;
import design.seekfolio.ingest.adapters.GreenhouseAdapter;
import design.seekfolio.ingest.adapters.LeverAdapter;
import design.seekfolio.ingest.adapters.WorkdayAdapter;
import design.seekfolio.jobs.BoardCount;
import design.seekfolio.jobs.LogoDomains;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the normalizer and one adapter per provider; every adapter gets the one polite client and the job families. */
@Configuration(proxyBeanMethods = false)
class IngestConfiguration {

    @Bean
    Normalizer normalizer(Clock clock) {
        return new Normalizer(clock);
    }

    @Bean
    JobFamilies jobFamilies(IngestProperties properties) {
        return new JobFamilies(properties);
    }

    @Bean
    GreenhouseAdapter greenhouseAdapter(PoliteHttpClient http, Clock clock, JobFamilies families) {
        return new GreenhouseAdapter(http, clock, families);
    }

    @Bean
    AshbyAdapter ashbyAdapter(PoliteHttpClient http, Clock clock, JobFamilies families) {
        return new AshbyAdapter(http, clock, families);
    }

    @Bean
    LeverAdapter leverAdapter(PoliteHttpClient http, Clock clock, JobFamilies families) {
        return new LeverAdapter(http, clock, families);
    }

    @Bean
    WorkdayAdapter workdayAdapter(PoliteHttpClient http, JobFamilies families) {
        return new WorkdayAdapter(http, families);
    }

    /** How many boards the registry holds as active, which {@code /api/jobs} reports as {@code boardCount}. */
    @Bean
    BoardCount boardCount(BoardRegistry registry) {
        return () -> registry.activeBoards().size();
    }

    /** What {@code /api/jobs} reads to name the logo of each posting's company. */
    @Bean
    LogoDomains logoDomains(IngestProperties properties) {
        Map<String, String> bySource = new HashMap<>();
        for (Board board : properties.boards()) {
            if (board.logoDomain() != null) {
                bySource.put(board.source(), board.logoDomain());
            }
        }
        return bySource::get;
    }
}
