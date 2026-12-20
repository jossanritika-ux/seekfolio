package design.seekfolio.ingest;

import java.util.Optional;

/** Lookup of what the store already has, scoped to ONE board. */
public interface KnownPostings {

    /** The stored posting with this source id on the board, if any. */
    Optional<KnownPosting> find(String sourceJobId);
}
