package design.seekfolio.ingest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SourceUnavailableExceptionTest {

    @Test
    void carriesOnlyTheHostAndTheStatus() {
        SourceUnavailableException e = new SourceUnavailableException("api.lever.co", 503);
        assertThat(e).hasMessage("api.lever.co answered 503").hasNoCause();
        assertThat(e.host()).isEqualTo("api.lever.co");
        assertThat(e.status()).isEqualTo(503);
    }

    @Test
    void reasonOnlyFailuresHaveStatusZero() {
        assertThat(SourceUnavailableException.noAnswer("h").status()).isZero();
        assertThat(SourceUnavailableException.refused("h").status()).isZero();
        assertThat(SourceUnavailableException.circuitOpen("h").status()).isZero();
        assertThat(SourceUnavailableException.tooLarge("h").status()).isZero();
    }
}
