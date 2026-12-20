# Fixtures

`raw/` is input; `golden/` is the output of the real `SOURCES` functions in
`seekfolio-site/live.js` for it (`make goldens`, clock frozen at 2026-12-19T12:00:00Z).

Recorded on 2026-12-19 by `tools/record-fixtures.mjs`, JSON re-indented but otherwise unchanged:

- `greenhouse-figma-*`: Figma's board list cut to its first 2 postings that pass `isDesign`, plus those two job details.
- `ashby-linear.json`: Linear's board, `jobs` cut to the first 5 postings that pass `isDesign`.
- `lever-palantir.json`: Palantir's board cut to the first 5 postings that pass `isDesign`.

Hand-written, `*-edge-*`: each is a real posting from the same provider reshaped for one case
(non-USD pay, hourly pay, null title, null url, `http://` url, `<script>` in the description,
future-dated `posted`, a fresh non-design posting, a USD salary range). The board token is the case name.

`workday-salesforce-*` are hand-written in the shape Workday's site answers (the list, and one detail per
requisition id). live.js has no browser Workday source, so they have no golden; `make goldens` and
`RawFixtures.boards()` skip them, and `WorkdayAdapterTest` reads them.
