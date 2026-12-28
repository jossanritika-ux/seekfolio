package design.seekfolio.jobs;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Unset or nonsensical {@code seekfolio.scans.*} values fall back to a cap, never to none. */
class ScanPropertiesTest {

    @Test
    void propertiesHaveSafeDefaults() {
        ScanProperties defaults = new ScanProperties(0, null, null);

        assertThat(defaults).isEqualTo(new ScanProperties(2, Duration.ofSeconds(3), Duration.ofSeconds(5)));
        assertThat(new ScanProperties(-1, Duration.ZERO, Duration.ofSeconds(-4)))
                .as("zero and negative mean 'not set', not 'no limit'")
                .isEqualTo(defaults);
        assertThat(new ScanProperties(1, Duration.ofSeconds(1), Duration.ofSeconds(2)))
                .isEqualTo(new ScanProperties(1, Duration.ofSeconds(1), Duration.ofSeconds(2)));
    }
}
