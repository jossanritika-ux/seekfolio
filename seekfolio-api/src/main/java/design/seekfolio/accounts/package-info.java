/**
 * Accounts: sign-in (email link, Google), sessions, and the per-user saved state and alerts.
 *
 * <p>May depend on {@code design.seekfolio.jobs} and {@code design.seekfolio.shared}; {@code jobs},
 * {@code ingest} and {@code contacts} must not depend on this package, and {@code ingest} reaches it
 * only through the {@code shared.CrawlEvents} interface. All checked by {@code ModuleBoundaryTest}.
 */
package design.seekfolio.accounts;
