package design.seekfolio.ingest.adapters;

import java.util.List;
import java.util.Optional;

import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.RawPosting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The offline re-derivation reads a stored payload with the adapters' own code: for every recorded
 * fixture, what {@code reparse} makes of the kept payload is the posting the fetch made, and no request
 * is needed to get there.
 */
class ReparseTest {

    static final Board SALESFORCE = new Board("workday", "salesforce", "Salesforce",
            new Board.Workday("salesforce.wd12", "salesforce", "External_Career_Site"));

    /** Every posting the four adapters read from the recorded fixtures, with the board it came from. */
    static List<Fetched> fixturePostings() {
        List<Fetched> all = new java.util.ArrayList<>();
        RawFixtures.boards().forEach(name -> {
            Board board = RawFixtures.board(name);
            RawFixtures.fetch(name).postings().forEach(p -> all.add(new Fetched(board, p)));
        });
        all.addAll(new WorkdayAdapter(StubHttp.fixtures()).fetch(SALESFORCE, RawFixtures.NOTHING_KNOWN).postings()
                .stream().map(p -> new Fetched(SALESFORCE, p)).toList());
        return all;
    }

    record Fetched(Board board, RawPosting posting) {
    }

    static Optional<RawPosting> reparse(Board board, RawPosting p) {
        return switch (board.provider()) {
            case "greenhouse" -> GreenhouseAdapter.reparse(board, p.sourceJobId(), p.rawPayload());
            case "ashby" -> AshbyAdapter.reparse(board, p.rawPayload());
            case "lever" -> LeverAdapter.reparse(board, p.rawPayload());
            case "workday" -> WorkdayAdapter.reparse(board, p.rawPayload());
            default -> throw new IllegalArgumentException(board.provider());
        };
    }

    @Test
    void everyRecordedPostingComesBackFromItsKeptPayloadWithoutAnyRequest() {
        List<Fetched> fetched = fixturePostings();

        assertThat(fetched.stream().map(f -> f.board().provider()).distinct())
                .containsExactlyInAnyOrder("greenhouse", "ashby", "lever", "workday");
        for (Fetched f : fetched) {
            assertThat(reparse(f.board(), f.posting())).as(f.posting().id()).contains(f.posting());
        }
    }

    @Test
    void aPayloadOfTheWrongShapeIsNothingRatherThanAFailure() {
        Board gh = new Board("greenhouse", "acme", "Acme");

        assertThat(GreenhouseAdapter.reparse(gh, "1", "{\"x\":1}")).isEmpty();
        assertThat(GreenhouseAdapter.reparse(gh, "1", "not json")).isEmpty();
        assertThat(AshbyAdapter.reparse(new Board("ashby", "acme", "Acme"), "[1]")).isEmpty();
        assertThat(LeverAdapter.reparse(new Board("lever", "acme", "Acme"), "{}")).isEmpty();
        assertThat(WorkdayAdapter.reparse(SALESFORCE, "{\"detail\":1}")).isEmpty();
    }
}
