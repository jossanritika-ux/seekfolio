package design.seekfolio.jobs;

import java.util.List;

/**
 * What the offline re-derivation of {@code countries} and {@code places} reads and writes: each stored
 * posting with the payload kept for it, and a write that touches those two columns and nothing else.
 */
public interface JobPlacesStore {

    /**
     * One stored posting that has a raw payload.
     *
     * @param id          the job id
     * @param source      the board, {@code "<provider>:<boardToken>"}
     * @param sourceJobId the posting's id on that board
     * @param company     the company name stored with the posting
     * @param payload     the JSON the adapter kept
     * @param countries   the stored {@code countries}
     * @param places      the stored {@code places}
     */
    record Stored(String id, String source, String sourceJobId, String company, String payload,
            List<String> countries, List<Place> places) {
    }

    /** At most {@code limit} postings with a payload whose id sorts after {@code afterId} (use {@code ""} to start), by id. */
    List<Stored> findWithPayloadAfter(String afterId, int limit);

    /**
     * Sets {@code countries} and {@code places} on one posting. Every other column, the content hash
     * included, keeps its value.
     */
    void updateCountriesAndPlaces(String id, List<String> countries, List<Place> places);
}
