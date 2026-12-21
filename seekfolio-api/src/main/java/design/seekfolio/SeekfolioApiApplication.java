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
 * Six run modes, chosen by {@code seekfolio.mode} (an argument, a system property or the
 * {@code SEEKFOLIO_MODE} environment variable): {@code serve}, the default, is the web API;
 * {@code crawl} runs one crawl with no web server and exits (see {@code ingest.CrawlRunner});
 * {@code crawl-worker} has no web server and stays up, running the emergency crawl requests users queue
 * (see {@code ingest.CrawlWorkerRunner}); {@code rederive} re-reads stored raw payloads to refill countries and places, offline (see {@code ingest.RederiveRunner}); {@code import-boards} and {@code probe-boards} probe companies for job boards, then exit (see {@code ingest.BoardImportRunner}, {@code ingest.BoardProbeRunner}).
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
     * The application, not yet running. In crawl, crawl-worker and rederive mode it is made web-free here, before the context
     * is created, because the web server cannot be switched off once the context exists. A mode
     * that is none of these fails the start rather than quietly serving.
     */
    public static SpringApplication application() {
        SpringApplication application = new SpringApplication(SeekfolioApiApplication.class);
        application.addListeners((ApplicationListener<ApplicationEnvironmentPreparedEvent>) event -> {
            String mode = event.getEnvironment().getProperty(MODE, "serve");
            switch (mode) {
                case "serve" -> { }
                case "crawl", "rederive", "crawl-worker", "import-boards", "probe-boards" -> application.setWebApplicationType(WebApplicationType.NONE);
                default -> throw new IllegalArgumentException(MODE + " must be serve, crawl, crawl-worker, rederive, import-boards or probe-boards");
            }
        });
        return application;
    }

    /**
     * Serve mode returns once the server is up, and crawl-worker mode keeps running (its polling thread holds the JVM). Crawl and rederive modes have done its one crawl by the time the
     * context is up, so the JVM exits with 0; a crawl that could not run throws out of
     * {@code run}, which ends the JVM with a non-zero code.
     */
    public static void main(String[] args) {
        ConfigurableApplicationContext context = application().run(args);
        String mode = context.getEnvironment().getProperty(MODE);
        if ("crawl".equals(mode) || "rederive".equals(mode) || "import-boards".equals(mode)
                || "probe-boards".equals(mode)) {
            System.exit(SpringApplication.exit(context));
        }
    }
}
