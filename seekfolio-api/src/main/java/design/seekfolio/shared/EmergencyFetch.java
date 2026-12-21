package design.seekfolio.shared;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * A small crawl of a few boards chosen for a user's fit rules. Used inside the crawler process;
 * the API never calls it and only enqueues requests through {@code CrawlRequests}.
 */
public interface EmergencyFetch {

    /** Picks at most {@code maxBoards} boards likely to hold jobs for these titles and places. */
    FetchPlan plan(Set<String> titles, List<Place> places, int maxBoards);

    /** Fetches each planned board in turn, reporting each outcome as it happens. */
    void run(FetchPlan plan, Consumer<BoardOutcome> progress);

    /** A place a user is willing to work. */
    record Place(String country, String region, String city) {
    }

    record FetchPlan(List<PlannedBoard> boards) {
    }

    record PlannedBoard(String boardId, String company, String logoDomain) {
    }

    /**
     * What happened to one board. {@code ok} is true only when the board was read. {@code skipped} is true when
     * it was not asked at all (locked by another fetch, read in the last hour, no longer crawlable), so a skip
     * is told apart from a failure: both are {@code ok=false}, but only a failure touched the network.
     */
    record BoardOutcome(String boardId, String company, String logoDomain, boolean ok, boolean skipped, int jobsFound) {
    }
}
