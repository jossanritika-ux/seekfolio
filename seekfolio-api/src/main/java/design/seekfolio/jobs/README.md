# `design.seekfolio.jobs`

The `Job` aggregate, its persistence, and the public read API
(`GET /api/jobs`, and `GET /api/jobs/{id}` for one open posting's text). This module never depends on `ingest` or `contacts`
(`ModuleBoundaryTest` enforces both directions) — it knows nothing about how
a posting arrived, only what one looks like once it has.

## The `Job` aggregate and schema

`Job` is a record with one constructor path, `Job.of(...)` — nothing else in
the codebase is allowed to call `new Job(...)` directly (an ArchUnit rule
checks this), because `Job.of` is where identity rules and hash computation
actually live, and a second construction path would be a second place for
those rules to drift out of sync.

- **`id`** is the string `seekfolio-site`'s frontend already used —
  `gh-<token>-<id>`, `as-<token>-<id>`, `lv-<token>-<id>`,
  `wd-<token>-<jobReqId>` — byte-identical to what the old JavaScript
  produced. It is **data, not a generated surrogate**: users' browser
  `localStorage` keys saved jobs off this string, so changing its shape for
  an existing posting would silently orphan a saved job.
- **`source`** is the board, `"<provider>:<boardToken>"` (e.g.
  `"greenhouse:figma"`) — the unit `ClosureSweep` and the crawl-success
  tracking operate on.
- **`contentHash`** covers every column that can change on a re-crawl
  (title, location, pay, description text, etc.) except the lifecycle
  timestamps themselves. An unchanged hash means the write is skipped
  entirely — not just cheap, but *absent*: a posting that hasn't changed
  produces no database write at all, which is what makes a 30-minute crawl
  of 24 boards affordable.
- **`countries`** is stored as `text[]` (migration V4) and is part of the
  hash, sorted, so a corrected list rewrites the row. `Job.of` adds the
  single `country` to it and sorts it, so equal content always hashes the
  same. V4 backfilled it from `country`; rows refresh fully on the next crawl.
- **`places`** is stored as `jsonb` (migration V5, default `[]`): a list of
  `Place(country, region, city)`, country always set, region and city may be
  null. It is part of the hash, in order, so a corrected place rewrites the
  row; V5 leaves existing rows `[]` and they refresh fully on the next crawl.
  The place resolver (`ingest.PlaceResolver`) reads the location the same way
  as the country resolver, so the countries of the places are the job's
  `countries`.
- **The list carries no text.** `JobResponse.Item` has `signals` (`JobSignals`:
  `yearsRequired`, `skills`, `sponsorship`) instead of `text`; they are computed
  from `descriptionText` when the response is built, so there is no column and
  no migration, and the existing ETag and rebuild rules apply. The text is read
  per request by `JobRepository.findOpenText(id)` (one parameterised
  `SELECT description_text ... WHERE id = :id AND closed_at IS NULL`) and served
  by `GET /api/jobs/{id}` as `{id, text}`. The list went from 2.1 MB to 0.17 MB
  raw (538 KB to 20 KB gzipped) for 295 postings. The patterns in
  `JobSignals` are ports of `live.js`'s; `JobSignalsTest` holds them to a table
  produced by the JavaScript originals.
- **`boardCount`** in the `/api/jobs` response comes from the `BoardCount`
  interface (implemented by the ingest configuration, like `LogoDomains`), so
  this package still knows nothing of ingest.
- **`sourceUpdatedAt`** is a different thing from `contentHash` and gates a
  different operation: it's the *source's own* last-modified stamp (read
  from a board's list response, where one exists), and it decides whether
  the **detail fetch** is skipped — before the posting's content is even
  known, let alone hashed. `contentHash` then separately gates the
  **write**, after the content is known. Conflating these two was an early
  design mistake (a hash can't gate a fetch that happens before the content
  it would hash exists) — they're kept as two fields for exactly that
  reason.

## The posting lifecycle

```
first_seen_at ──────────────────────────────────────────▶
     │                last_seen_at (bumped on every crawl
     │                 that still finds this posting)
     │                        │
     ▼                        ▼
  [ open ] ───────────────────────────────▶ [ closed, closed_at set ]
     ▲                                              │
     └──────────────── reopened (closed_at = NULL) ─┘
             if the posting is seen again
```

`JobRepository.upsertAll` sets `last_seen_at = GREATEST(existing, new)` and
clears `closed_at` whenever a posting reappears — a board taking a posting
down and back up (or a transient crawl miss) un-closes it rather than
leaving a stale `closed_at`. `ClosureSweep` is the only thing that sets
`closed_at`, and only for a posting absent from its board's last three
*successful* crawls in a row (never from a crawl that failed outright, and
held back entirely for a board that answers suspiciously empty — see the
`ingest` README). A closed posting just stops appearing in `findAllOpen()`;
it is deleted, with its `job_raw` row, only once it has been closed longer
than `seekfolio.ingest.retention.closed-days` (60 days by default, 0 keeps it
for ever; `JobRepository.deleteClosedBefore`, run by `ingest.RetentionService`
at the end of a crawl). An open posting is never deleted.

## Why `posted_precision` exists

A posting's `postedAt` instant is not always a real timestamp. Some sources
give only a date (no hour), and a handful post-date their own listing — if
`Job.of` clamped that forward-dated instant to "now" without recording
anything else, the posting would look like it arrived at this exact moment,
which the source never actually told us. `postedPrecision` (`TIMESTAMP` vs
`DATE`) carries that distinction through to the API, where it decides
whether `posted` is sent as a full instant or a bare `YYYY-MM-DD` string.

This matters concretely for the frontend's "Popping up now" row, which only
shows postings inside a 24-hour window: a `DATE`-precision posting has no
hour to compare against that window honestly, and showing it there anyway
would claim a freshness the source never stated. Losing `postedPrecision`
would make that row silently promise more than the data supports.
