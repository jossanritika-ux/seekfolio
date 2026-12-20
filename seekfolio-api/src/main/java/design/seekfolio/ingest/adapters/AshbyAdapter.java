package design.seekfolio.ingest.adapters;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import design.seekfolio.ingest.Board;
import design.seekfolio.ingest.BoardResult;
import design.seekfolio.ingest.CountryResolver;
import design.seekfolio.ingest.KnownPostings;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.RawPosting;
import design.seekfolio.ingest.SourceAdapter;

import static design.seekfolio.ingest.adapters.Payloads.*;

/**
 * {@code SOURCES.ashby} in live.js: one request for the whole board, which already carries
 * every description, so there is no detail request and nothing to gate.
 */
public final class AshbyAdapter implements SourceAdapter {

    private final PoliteHttpClient http;
    private final Clock clock;

    public AshbyAdapter(PoliteHttpClient http, Clock clock) {
        this.http = http;
        this.clock = clock;
    }

    @Override
    public String provider() {
        return "ashby";
    }

    @Override
    public BoardResult fetch(Board board, KnownPostings known) {
        if (!provider().equals(board.provider())) {
            throw new IllegalArgumentException("not an ashby board");
        }
        String url = "https://api.ashbyhq.com/posting-api/job-board/" + board.token();
        BoardDocument document = getBoardDocument(http, url);
        List<JsonNode> jobs = postingArray(document.get("jobs"), url);
        Instant now = clock.instant();
        List<RawPosting> postings = new ArrayList<>();
        for (JsonNode j : jobs) {
            JsonNode listed = j.get("isListed");
            boolean unlisted = listed != null && listed.isBoolean() && !listed.asBoolean();
            if (unlisted || !(isDesign(text(j, "title")) || fresh(instant(text(j, "publishedAt")), now))) {
                continue;
            }
            String id = idText(j, "id");
            String title = text(j, "title");
            String jobUrl = text(j, "jobUrl");
            if (!safeId(id) || blank(title) || blank(jobUrl)) {
                continue;
            }
            List<String> places = new ArrayList<>();
            places.add(text(j, "location"));
            for (JsonNode s : list(j.get("secondaryLocations"))) {
                places.add(text(s, "location"));
            }
            String workplace = firstNonEmpty(text(j, "workplaceType"), j.path("isRemote").asBoolean() ? "Remote" : "");
            postings.add(new RawPosting("as-" + board.token() + "-" + id, board.source(), id, board.company(), title,
                    joinNonEmpty("; ", places), workplace, text(j, "publishedAt"), jobUrl,
                    text(j, "descriptionPlain"), text(j, "descriptionHtml"), null, instant(text(j, "updatedAt")),
                    // Ashby gives a country NAME (postalAddress.addressCountry); a region such as "European Union" resolves to none.
                    CountryResolver.resolve(text(j.path("address").path("postalAddress"), "addressCountry")).orElse(null),
                    rawPayload(j)));
        }
        return new BoardResult(board, postings, List.of(), List.of(), document.bytes());
    }
}
