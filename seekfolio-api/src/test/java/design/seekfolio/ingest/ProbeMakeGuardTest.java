package design.seekfolio.ingest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code make import-boards} and {@code make probe-boards} must refuse before they start anything. MVN is
 * replaced by a command that would leave a marker file, so a guard that let the run through would be seen.
 */
class ProbeMakeGuardTest {

    private record Run(int exit, String output) {
    }

    private static Run make(Path marker, String... args) throws IOException, InterruptedException {
        Path root = Path.of("..").toAbsolutePath().normalize();
        List<String> command = new java.util.ArrayList<>(List.of("make", "-C", root.toString(),
                "MVN=touch " + marker, "ENV_FILE=/nonexistent"));
        command.addAll(List.of(args));
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(p.getInputStream().readAllBytes());
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        return new Run(p.exitValue(), output);
    }

    @Test
    void importBoardsRefusesWithoutLiveCrawl(@TempDir Path dir) throws Exception {
        Path marker = dir.resolve("started");

        Run run = make(marker, "import-boards", "FILE=" + dir.resolve("seed.txt"));

        assertThat(run.exit()).isNotZero();
        assertThat(run.output()).contains("refusing: make import-boards contacts the REAL job boards");
        assertThat(marker).doesNotExist();
    }

    @Test
    void probeBoardsRefusesWithoutLiveCrawl(@TempDir Path dir) throws Exception {
        Path marker = dir.resolve("started");

        Run run = make(marker, "probe-boards");

        assertThat(run.exit()).isNotZero();
        assertThat(run.output()).contains("refusing: make probe-boards contacts the REAL job boards");
        assertThat(marker).doesNotExist();
    }

    @Test
    void aWrongLiveCrawlValueStillRefuses(@TempDir Path dir) throws Exception {
        Path marker = dir.resolve("started");

        assertThat(make(marker, "probe-boards", "LIVE_CRAWL=true").exit()).isNotZero();
        assertThat(make(marker, "import-boards", "FILE=x", "LIVE_CRAWL=1").exit()).isNotZero();
        assertThat(marker).doesNotExist();
    }

    @Test
    void importBoardsWithoutAFileRefusesEvenWhenLiveCrawlIsGiven(@TempDir Path dir) throws Exception {
        Path marker = dir.resolve("started");

        Run run = make(marker, "import-boards", "LIVE_CRAWL=yes");

        assertThat(run.exit()).isNotZero();
        assertThat(run.output()).contains("say which seed file to read");
        assertThat(marker).doesNotExist();
    }
}
