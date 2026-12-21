# Task 8 report: account deletion, data export, purge

Built: `DELETE /api/me` (204, CSRF required, sets deleted_at and revokes all sessions in one statement, clears the cookie), `GET /api/me/export` (account row without hashes, profile, fit rules, saved jobs, applications, searches, alert settings, alerted job ids), `AccountPurgeService.purgeDueBefore(Instant)` (deletes users with deleted_at <= instant - purge-after, plus their login_tokens by address; the rest cascades), `PurgeListener` (registered after `AlertListener`, runs on every crawl completion; bus contains failures), `seekfolio.accounts.purge-after: P7D` (`AccountsProperties.purgeAfter`, default P7D).

Files: AccountLifecycleController, AccountLifecycleRepository, JdbcAccountLifecycleRepository (not web-only, so the crawl process can purge), AccountPurgeService, PurgeListener, AccountLifecycleIT (8 tests), AccountsProperties + application.yml, four test files updated for the new record component.

Checks: `make check` exit 0; `env -i ... make verify`: 226 tests, 0 failures, 0 errors, 0 skipped, BUILD SUCCESS.

Notes: no migration needed (V9 not used). The IT was written before the implementation but I did not run it red on its own.
