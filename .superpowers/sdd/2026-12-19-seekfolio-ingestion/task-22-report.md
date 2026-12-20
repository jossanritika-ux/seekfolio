# Task 22 report: production profile + 60-day retention

## A. Production profile
- `seekfolio-api/src/main/resources/application-prod.yml`: server.address 127.0.0.1, forward-headers-strategy none, trust-forwarded true, rate-limit 20/20, cors-origin `${SEEKFOLIO_API_CORS_ORIGIN}` (no default). application.yml dev defaults unchanged apart from the new retention key.
- `jobs/ProdApiGuard` (`@Profile("prod")`): stops start-up with a message naming SEEKFOLIO_API_CORS_ORIGIN when the origin is unset (placeholder left unresolved by the binder) or not an https scheme+host(+port) origin.
- Tests: `ProdProfileTest` (binding with the variable set; unset, http://, path, bare host all fail; dev defaults untouched without the profile). The last-hop X-Forwarded-For rule already had tests (`JobApiContractTest.forwardedForIsIgnoredUnlessTrusted`, `trustedForwardedForSeparatesClientsBehindTheProxy`); none added.
- Docs: `seekfolio-api/README.md` (config row + "Production profile" section).

## B. Retention
- `seekfolio.ingest.retention.closed-days` (default 60, env SEEKFOLIO_INGEST_RETENTION_CLOSED_DAYS via relaxed binding; 0 disables; negative stops start-up).
- `JobRepository.deleteClosedBefore(cutoff, batchSize)`; `JdbcJobRepository` runs one parameterized DELETE per 500-row batch (job_raw goes by ON DELETE CASCADE). SqlConstructionTest stays green.
- `ingest/RetentionService.purgeExpired()` logs only the number deleted; a failure is logged by class and does not fail the crawl.
- `LockedCrawl` runs crawl then purge inside the lock (crawl mode and scheduler share it; serve mode never reaches it). Its constructor gained a RetentionService.
- Tests: `RetentionServiceTest` (unit), `RetentionServiceIT` (Testcontainers: 61 days deleted with raw, 59 kept, open never, 0 disables, batching), `LockedCrawlTest` (purge after crawl inside lock; not when locked).
- Docs: ingest/README.md, jobs/README.md, ClosureSweep javadoc.

## Checks
See the final message for counts.
