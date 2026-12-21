package design.seekfolio.shared;

/**
 * The job families a title can belong to ({@code design}, {@code tech}, {@code sales}, {@code marketing}),
 * as the crawl's configuration defines them. Lets a saved search ask "is this title in family X" with the
 * same rule the crawl used to keep the posting, without {@code accounts} knowing {@code ingest}.
 */
@FunctionalInterface
public interface TitleFamilies {

    /** Whether {@code title} fits the named family; {@code false} for a family that is not known. */
    boolean fits(String family, String title);
}
