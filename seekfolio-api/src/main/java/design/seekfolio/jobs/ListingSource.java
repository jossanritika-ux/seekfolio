package design.seekfolio.jobs;

import java.util.List;

/** A store that can list the open postings with what their text says, without handing over the text. */
public interface ListingSource {

    /** One open posting for the list: the job, whose text may be left out, and what its text says. */
    record Listing(Job job, JobSignals signals) {
    }

    /** Every open posting as {@link JobRepository#findAllOpen} orders them. */
    List<Listing> findAllOpenListings();
}
