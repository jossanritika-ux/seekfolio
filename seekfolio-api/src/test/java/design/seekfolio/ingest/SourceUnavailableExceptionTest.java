package design.seekfolio.ingest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SourceUnavailableExceptionTest {

    @Test
    void carriesOnlyTheHostAndTheStatus() {
        SourceUnavailableException e = new SourceUnavailableException("api.lever.co", 503);
        assertThat(e).hasMessage("api.lever.co answered 503").hasNoCause();
        assertThat(e.host()).isEqualTo("api.lever.co");
    }
}
