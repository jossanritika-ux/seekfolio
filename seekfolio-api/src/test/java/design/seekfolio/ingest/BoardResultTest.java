package design.seekfolio.ingest;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BoardResultTest {

    @Test
    void keepsItsOwnCopyOfTheLists() {
        Board board = new Board("lever", "acme", "Acme");
        List<String> unchanged = new ArrayList<>(List.of("1"));
        List<String> failed = new ArrayList<>(List.of("9"));
        List<RawPosting> postings = new ArrayList<>();
        BoardResult result = new BoardResult(board, postings, unchanged, failed);

        unchanged.add("2");
        failed.add("8");
        postings.add(new RawPosting("id", "s", "j", "c", "t", "", "", null, "u", null, null, null, null, null, ""));

        assertThat(result.unchangedSourceJobIds()).containsExactly("1");
        assertThat(result.failedSourceJobIds()).containsExactly("9");
        assertThat(result.postings()).isEmpty();
    }
}
