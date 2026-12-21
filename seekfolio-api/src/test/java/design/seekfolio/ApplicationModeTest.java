package design.seekfolio;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@code seekfolio.mode} is validated before any context or database exists, so no Docker is needed. */
class ApplicationModeTest {

    @Test
    void anUnknownModeStopsTheStartInsteadOfQuietlyServing() {
        SpringApplication application = SeekfolioApiApplication.application();

        assertThatThrownBy(() -> application.run("--seekfolio.mode=crwal"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("seekfolio.mode must be serve, crawl, crawl-worker, rederive, import-boards or probe-boards");
    }
}
