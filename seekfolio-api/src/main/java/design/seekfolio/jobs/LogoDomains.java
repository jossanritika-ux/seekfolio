package design.seekfolio.jobs;

/**
 * The website host of the company behind a board, from which the frontend draws its logo. The boards live
 * in the ingest configuration; this is the one thing of them the read API needs, so it is asked for by
 * source and the jobs package knows nothing of ingest.
 */
@FunctionalInterface
public interface LogoDomains {

    /** No board has a logo domain. */
    LogoDomains NONE = source -> null;

    /** The logo domain of the board {@code "<provider>:<token>"}, or {@code null} when it has none or is unknown. */
    String forSource(String source);
}
