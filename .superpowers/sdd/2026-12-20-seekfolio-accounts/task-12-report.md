# Task 12 report: account features in Profile > Settings, Save this search, import prompt

Status: done. Tests: `npm test` in tools/ 159 passed, 0 failed, 0 skipped; `make check` exit 0 (Java 1639 passed, 0 failed, 0 skipped).

## What changed
- `seekfolio-site/account.js` (new): job alerts radios, saved searches list, Your data (download, delete with the app's confirm modal), Sign out, the Save this search button, and the Today import banner. All user strings go through `esc`.
- `app.js`: imports and wires account.js; Settings tab appends the blocks after the existing panel; Today shows the banner at the top.
- `live.js`: one hook, the button in the existing search/sort row (`h.saveSearch`).
- `session.js`: new `hasLocalState()`; `importLocalState` now trims to the server's rules and returns `{status, saved, applications, skipped}`.
- `api.js`: a failed call's error now carries `code` (the API's `error` field) so the page can show the API's refusal.
- Tests: `account-settings`, `account-banner`, `account-banner-copy`, `account-import`, harness `account-harness.mjs`; `api-client.test.mjs` updated for the new import result.

## Decisions and things to know
- CSP unchanged. The download is a Blob URL on an `<a download>` (the app's existing `download` helper), not a fetch, so `connect-src 'self'` does not apply.
- Banner appears only when saved jobs or applications exist and were not copied yet. Profile and fit rules alone do not count (an untouched browser holds the sample ones). The check sends nothing and makes no API call when there is nothing to offer.
- Import mapping against StateValidator: strings clipped to 2000 (names to 100), NUL removed, non-text profile values dropped, job ids not matching `[A-Za-z0-9_-]{1,100}` and statuses not matching the status pattern are skipped, duplicates by job id dropped, 500 cap. A saved job or application the server refuses (400/404/409) is skipped and counted; any other failure stops the copy so it can be retried. Backend untouched. Cannot be mapped: ids with other characters (skipped), timelines/messages/resume versions (never part of the import).
- Save this search maps only real filters: job-title chips, Country/State/City, and the Location rule when it names one mode (Remote only, Hybrid, On-site; "Remote or hybrid" is left out). `minPay` is not sent: the salary floor is a fit rule, not a filter, and always has a value. `families` is not sent: the page has no family filter.
- The new button on Jobs is the one visible change on that page; the Settings blocks and Today banner are the other requested ones.

## Not changed
hero-*, portal-*, bubbles-* files; CSP; backend.
