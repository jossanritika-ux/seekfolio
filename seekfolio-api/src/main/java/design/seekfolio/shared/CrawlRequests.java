package design.seekfolio.shared;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import design.seekfolio.shared.EmergencyFetch.Place;

/**
 * How the serving API asks for an emergency crawl and reads how it is going. The crawler is a separate
 * process: the API only enqueues, and never fetches a job board. {@code ingest} implements this over the
 * request queue; until then {@link CrawlRequestsConfiguration} supplies a stand-in.
 */
public interface CrawlRequests {

    /** Queues a request for this user. */
    void enqueue(UUID userId, Demand demand);

    /** The user's latest request, or empty when they have had none. */
    Optional<Status> statusOf(UUID userId);

    /** What a user is looking for: the titles they want and the places they would work. No places: anywhere. */
    record Demand(Set<String> titles, List<Place> places) {

        public Demand {
            titles = Set.copyOf(titles);
            places = List.copyOf(places);
        }

        /** The same for the same titles and places, whatever their order or case; nothing else goes into it. */
        public String fingerprint() {
            StringBuilder text = new StringBuilder();
            new TreeSet<>(titles.stream().map(t -> t.strip().toLowerCase(Locale.ROOT)).toList())
                    .forEach(t -> text.append("t:").append(t).append('\n'));
            places.stream().map(p -> (p.country() + "|" + p.region() + "|" + p.city()).toLowerCase(Locale.ROOT))
                    .sorted(Comparator.naturalOrder()).forEach(p -> text.append("p:").append(p).append('\n'));
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(text.toString().getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
            }
        }
    }

    enum State { QUEUED, RUNNING, DONE, FAILED }

    /** The latest request of a user: the fingerprint of what it was for, and how far it got. */
    record Status(String fingerprint, State state) {
    }
}
