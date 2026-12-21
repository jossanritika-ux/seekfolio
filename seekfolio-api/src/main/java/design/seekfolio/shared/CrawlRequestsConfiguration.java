package design.seekfolio.shared;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * The {@link CrawlRequests} stand-in, used only while {@code ingest} provides none. In {@code prod} it
 * refuses to start: a stand-in there would accept requests and crawl nothing, silently.
 */
@Configuration(proxyBeanMethods = false)
class CrawlRequestsConfiguration {

    @Bean
    @ConditionalOnMissingBean(CrawlRequests.class)
    LoggingCrawlRequests loggingCrawlRequests(Environment environment) {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("no CrawlRequests implementation: the crawl request queue is not installed");
        }
        return new LoggingCrawlRequests();
    }
}
