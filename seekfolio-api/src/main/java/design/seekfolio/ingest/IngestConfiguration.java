package design.seekfolio.ingest;

import java.time.Clock;

import design.seekfolio.ingest.adapters.AshbyAdapter;
import design.seekfolio.ingest.adapters.GreenhouseAdapter;
import design.seekfolio.ingest.adapters.LeverAdapter;
import design.seekfolio.ingest.adapters.WorkdayAdapter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the normalizer and one adapter per provider; every adapter gets the one polite client. */
@Configuration(proxyBeanMethods = false)
class IngestConfiguration {

    @Bean
    Normalizer normalizer(Clock clock) {
        return new Normalizer(clock);
    }

    @Bean
    GreenhouseAdapter greenhouseAdapter(PoliteHttpClient http, Clock clock) {
        return new GreenhouseAdapter(http, clock);
    }

    @Bean
    AshbyAdapter ashbyAdapter(PoliteHttpClient http, Clock clock) {
        return new AshbyAdapter(http, clock);
    }

    @Bean
    LeverAdapter leverAdapter(PoliteHttpClient http, Clock clock) {
        return new LeverAdapter(http, clock);
    }

    @Bean
    WorkdayAdapter workdayAdapter(PoliteHttpClient http) {
        return new WorkdayAdapter(http);
    }
}
