package design.seekfolio.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

class RegistryLogoDomainsTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-27T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void readsTheBoardTableOnceWhenNoBoardsAreConfigured() {
        BoardRegistry registry = mock(BoardRegistry.class);
        when(registry.activeBoards()).thenReturn(List.of(new Board("greenhouse", "figma", "Figma", null, "figma.com")));
        RegistryLogoDomains logos = new RegistryLogoDomains(List.of(), registry, clock);

        assertThat(logos.forSource("greenhouse:figma")).isEqualTo("figma.com");
        assertThat(logos.forSource("greenhouse:other")).isNull();
        verify(registry, times(1)).activeBoards();
    }

    @Test
    void fallsBackToTheConfiguredBoardsWhenTheTableCannotBeRead() {
        BoardRegistry registry = mock(BoardRegistry.class);
        when(registry.activeBoards()).thenThrow(new IllegalStateException("down"));
        RegistryLogoDomains logos = new RegistryLogoDomains(
                List.of(new Board("lever", "a", "A", null, "a.com")), registry, clock);

        assertThat(logos.forSource("lever:a")).isEqualTo("a.com");
    }
}
