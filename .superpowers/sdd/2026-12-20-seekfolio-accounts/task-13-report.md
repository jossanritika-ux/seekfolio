# Task 13 report: credential cleanup

Built: CredentialCleanupService (purgeExpiredSessions, purgeSpentTokens), two statements in JdbcAccountLifecycleRepository (not web-only, so the crawl process can run them), CleanupProperties (enabled, token-grace P7D, floor one hour = send-limit window), CredentialCleanupListener (after PurgeListener, failure logged by class), CredentialCleanupScheduler (web only, P1D, initial delay PT10M), application.yml, docs and README.
Tests: CredentialCleanupIT (6), CredentialCleanupDisabledIT (1), AccountsPropertiesTest, SqlConstructionTest.
Checks: make check passed; env -i make verify: 233 ITs/tests, 0 failures, 0 skipped, BUILD SUCCESS.
