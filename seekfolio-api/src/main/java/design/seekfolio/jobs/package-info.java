/**
 * Job search and retrieval. Owns the canonical job representation and the
 * query surface the site calls.
 *
 * <p>This package must not depend on {@code design.seekfolio.ingest}: ingestion
 * depends on jobs, never the reverse. The rule is enforced by
 * {@code ModuleBoundaryTest}, not by convention.
 */
package design.seekfolio.jobs;
