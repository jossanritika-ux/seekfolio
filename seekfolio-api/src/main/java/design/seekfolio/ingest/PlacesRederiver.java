package design.seekfolio.ingest;

import java.util.List;
import java.util.Optional;

import design.seekfolio.ingest.adapters.AshbyAdapter;
import design.seekfolio.ingest.adapters.GreenhouseAdapter;
import design.seekfolio.ingest.adapters.LeverAdapter;
import design.seekfolio.ingest.adapters.WorkdayAdapter;
import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobPlacesStore;
import org.springframework.stereotype.Service;

/**
 * Re-derives {@code countries} and {@code places} of stored postings from the payload kept in
 * {@code job_raw}, with the adapters' own parsing and the {@link Normalizer}; see
 * {@link RederiveRunner}. It has no HTTP client and no adapter instance, so it cannot reach the network.
 *
 * <p>Only those two columns are written. The content hash is deliberately left alone: the next crawl
 * computes a hash that includes the new values, sees it differs and rewrites the row in full, which is the
 * correct outcome; recomputing it here from a payload rather than a fresh read could only add a way to
 * disagree with the crawl. Posting text is never logged or counted.
 */
@Service
public class PlacesRederiver {

    private static final int PAGE = 200;

    /** What one run did; {@code updated + unchanged + unparsable} is the number of postings with a payload. */
    public record Result(int updated, int unchanged, int unparsable) {
    }

    private final JobPlacesStore store;
    private final Normalizer normalizer;

    public PlacesRederiver(JobPlacesStore store, Normalizer normalizer) {
        this.store = store;
        this.normalizer = normalizer;
    }

    public Result run() {
        int updated = 0;
        int unchanged = 0;
        int unparsable = 0;
        String after = "";
        while (true) {
            List<JobPlacesStore.Stored> page = store.findWithPayloadAfter(after, PAGE);
            for (JobPlacesStore.Stored stored : page) {
                after = stored.id();
                Optional<Job> job = derive(stored);
                if (job.isEmpty()) {
                    unparsable++;
                } else if (job.get().countries().equals(stored.countries()) && job.get().places().equals(stored.places())) {
                    unchanged++;
                } else {
                    store.updateCountriesAndPlaces(stored.id(), job.get().countries(), job.get().places());
                    updated++;
                }
            }
            if (page.size() < PAGE) {
                return new Result(updated, unchanged, unparsable);
            }
        }
    }

    /** The job the stored payload gives today, or empty when it cannot be read; never throws. */
    private Optional<Job> derive(JobPlacesStore.Stored stored) {
        try {
            int colon = stored.source().indexOf(':');
            if (colon < 0 || stored.payload() == null) {
                return Optional.empty();
            }
            String provider = stored.source().substring(0, colon);
            String token = stored.source().substring(colon + 1);
            // A Workday board needs address parts to exist; none is ever requested here.
            Board board = "workday".equals(provider)
                    ? new Board(provider, token, stored.company(), new Board.Workday("unused", "unused", "unused"))
                    : new Board(provider, token, stored.company());
            Optional<RawPosting> raw = switch (provider) {
                case "greenhouse" -> GreenhouseAdapter.reparse(board, stored.sourceJobId(), stored.payload());
                case "ashby" -> AshbyAdapter.reparse(board, stored.payload());
                case "lever" -> LeverAdapter.reparse(board, stored.payload());
                case "workday" -> WorkdayAdapter.reparse(board, stored.payload());
                default -> Optional.empty();
            };
            // The same posting: a payload that parses to another one is not trusted to say where this one is.
            return raw.filter(r -> r.source().equals(stored.source()) && r.sourceJobId().equals(stored.sourceJobId()))
                    .flatMap(normalizer::normalize);
        } catch (RuntimeException e) {
            return Optional.empty(); // deliberately not logged: the message could carry posting content
        }
    }
}
