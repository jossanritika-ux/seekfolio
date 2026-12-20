package design.seekfolio;

import java.time.Clock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * Two run modes, chosen by {@code seekfolio.mode} (an argument, a system property or the
 * {@code SEEKFOLIO_MODE} environment variable): {@code serve}, the default, is the web API;
 * {@code crawl} runs one crawl with no web server and exits (see {@code ingest.CrawlRunner}).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class SeekfolioApiApplication {

    static final String MODE = "seekfolio.mode";

    /** The one wall clock; code that stamps times takes it so tests can fix it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * The application, not yet running. In crawl mode it is made web-free here, before the context
     * is created, because the web server cannot be switched off once the context exists. A mode
     * that is neither of the two fails the start rather than quietly serving.
     */
    public static SpringApplication application() {
        SpringApplication application = new SpringApplication(SeekfolioApiApplication.class);
        application.addListeners((ApplicationListener<ApplicationEnvironmentPreparedEvent>) event -> {
            String mode = event.getEnvironment().getProperty(MODE, "serve");
            switch (mode) {
                case "serve" -> { }
                case "crawl" -> application.setWebApplicationType(WebApplicationType.NONE);
                default -> throw new IllegalArgumentException(MODE + " must be serve or crawl");
            }
        });
        return application;
    }

    /**
     * Serve mode returns once the server is up. Crawl mode has done its one crawl by the time the
     * context is up, so the JVM exits with 0; a crawl that could not run throws out of
     * {@code run}, which ends the JVM with a non-zero code.
     */
    public static void main(String[] args) {
        ConfigurableApplicationContext context = application().run(args);
        if ("crawl".equals(context.getEnvironment().getProperty(MODE))) {
            System.exit(SpringApplication.exit(context));
        }
    }
}
