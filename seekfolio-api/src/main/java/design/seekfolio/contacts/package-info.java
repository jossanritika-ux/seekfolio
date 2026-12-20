/**
 * Hiring contacts — the Hunter lookup proxy, switched off by default.
 *
 * <p>May depend on {@code design.seekfolio.ingest.PoliteHttpClient} and nothing else in
 * {@code ingest}; {@code design.seekfolio.jobs} must not depend on this package. Both are
 * checked by {@code ModuleBoundaryTest}.
 */
package design.seekfolio.contacts;
