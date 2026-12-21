# `design.seekfolio.ingest`

Fetches job postings from public company job boards, turns them into
`design.seekfolio.jobs.Job`s, and stores them. The only module allowed to
reach the network — see the root README's Security posture section for why
that matters, and [`seekfolio-api/README.md`](../../../../../../README.md)
for the module boundary that enforces it.

> Boards come from the `board` registry (tiers, learned history, emergency crawl, probing): see "Board registry, tiers and the emergency crawl" in `seekfolio-api/README.md`. The text below still describes one board's crawl.

## How a crawl runs end to end

```
CrawlRunner (every 6 hours by default, externally scheduled: `make crawl`;
or CrawlScheduler, in-app and off unless seekfolio.ingest.schedule.enabled=true)
  └─ LockedCrawl: one crawl at a time (PostgreSQL advisory lock)
       └─ CrawlService.crawlAll()   (boards staggered per source)
       for each configured Board, independently (one board's failure
       never stops the others — its token:provider name lands in
       failedSources instead):
         ├─ build KnownPostings for this board (what the store already
         │    has: each posting's source_updated_at)
         ├─ SourceAdapter.fetch(board, known)
         │    → BoardResult(postings, unchangedSourceJobIds, failedSourceJobIds)
         ├─ Normalizer.normalize(RawPosting) for each fetched posting
         │    (Optional<Job> — empty means "skip this one", never a throw)
         ├─ JobRepository.upsertAll(jobs)        — content-hash gated writes
         ├─ JobRepository.markSeen(unchanged ∪ failed ids)
         │    — both count as "the board still has this", just not
         │      re-fetched or re-parsed this crawl
         ├─ JobRawStore — the raw payload behind each posting, kept so a
         │    parser can be re-run later without re-fetching
         └─ ClosureSweep (only for boards that crawled successfully) —
              closes a posting absent from its board's last 3 successful
              crawls in a row; a board that suddenly answers empty while
              it still has open postings stored is held, not swept — an
              empty answer is more likely an outage than every job vanishing
       └─ RetentionService.purgeExpired()   (after the last board, still
            inside the lock) — deletes postings closed more than
            seekfolio.ingest.retention.closed-days (60) days ago, with
            their job_raw rows, 500 per statement; 0 disables it; open
            postings are never deleted; logs only the number deleted.
            Crawl mode and the in-app timer only, never serve mode.
```

**Two different levels of retry, easy to conflate.** A single HTTP request
(one list call, one detail call) is retried by `DefaultPoliteHttpClient`
itself — up to `max-retries` (3) times, with exponential backoff, on 429 or
a 5xx response, and a per-host circuit breaker opens after repeated failures
so a dead host stops being hammered. That is request-level, and it's already
exhausted by the time `SourceUnavailableException` is thrown.

A **whole board** failing (the exception above, from its list call) is
**not** retried within the same crawl — `CrawlService` records it in
`failedSources` and moves on to the next board. There's no immediate
second attempt, deliberately: the schedule itself is the retry. The next
crawl, 6 hours later (the external scheduler's interval; `seekfolio.ingest.schedule.interval` for the in-app timer), tries that
board again from scratch, and `ClosureSweep`'s "three successful crawls in
a row" rule already tolerates one bad crawl without closing anything — a
board that's down for one cycle doesn't look any different to the rest of
the system than a board that's briefly slow. Retrying a whole board
immediately would usually just hit the same failure again (a host that's
down doesn't typically recover in seconds) for no benefit over waiting for
the next scheduled pass.

## Adding a new source adapter

A `SourceAdapter` implements one method:

```java
BoardResult fetch(Board board, KnownPostings known);
```

Look at `adapters/GreenhouseAdapter.java` first — it is the simplest of the
four and shows every rule below in practice. Then:

1. **Every request goes through `PoliteHttpClient`** (`get`/`post`, or the `getBody`/`postJson`
   shortcuts), and every call names a `ResponseKind`: `LIST` for the board's own
   list (the 32 MB cap), `DETAIL` for anything else (the 2 MB cap). Never `java.net.http` or any other HTTP class directly — an ArchUnit rule
   fails the build if an adapter bypasses it.
2. **Never fetch a URL the payload supplies.** A source's own response may
   contain a URL (Greenhouse's `absolute_url`, a Workday `externalPath`);
   that value is only ever *stored* as the posting's link. Every URL actually
   requested is built from `Board` configuration plus an id validated against
   a strict pattern (`^[A-Za-z0-9_-]{1,64}$` for Greenhouse/Ashby/Lever ids;
   Workday's `externalPath` has its own stricter path pattern, since it
   arrives as a path rather than a short id). This is the SSRF rule a
   hostile or compromised upstream response cannot get around — see
   `Payloads.java` for the validation helpers every adapter shares.
3. **One bad posting never fails the board.** A null/blank title or URL is
   skipped; a failing detail fetch for one posting lands its id in
   `failedSourceJobIds` (so closure treats it as "seen, unknown" rather than
   "gone") and the rest of the board continues. Only a failing **list** call
   throws `SourceUnavailableException`, and that carries a host and a status
   only — never a response body, a URL, or posting content.
3b. **Detail-fetch gating is an optimization, not a correctness
   requirement.** When a source gives a per-posting change stamp
   (Greenhouse/Ashby's `updated_at`), a posting whose stamp matches what the
   store already has skips its detail fetch and goes in
   `unchangedSourceJobIds` instead. Workday gives no such stamp; its known-ness
   is instead a lookup by a stable key derived from `externalPath`, refreshed
   periodically (`seekfolio.ingest.workday-refresh-days`) rather than on
   every crawl.
3c. **Which postings to read is the job families' decision**, not the adapter's:
   ask `JobFamilies.matches(title)` (built from `seekfolio.ingest.families`, see
   the config table in `seekfolio-api/README.md`) and read only what fits an
   enabled family. There is no "fresh posting of any title" extra any more;
   `seekfolio.ingest.legacy-fresh-extras` brings it back for the parity tests
   only, and the two-argument adapter constructors (`new GreenhouseAdapter(http, clock)`)
   mean exactly that legacy rule.
4. **Raw payload retention.** `RawPosting.rawPayload` carries the JSON this
   adapter used (capped at 200,000 characters; oversized becomes `""`), fed
   into `job_raw` by `CrawlService` — never the hash, never `Job` itself.
   It is semantically identical JSON re-serialized from the parsed response,
   not the original bytes (whitespace normalized, a duplicate key keeps only
   its last value) — fine for re-parsing, not for byte-for-byte audit.
5. **The board list is configuration**, not code — add the new provider's
   boards under `seekfolio.ingest.boards` in `application.yml` (with the company's
   `logoDomain`), and if the
   provider is one the frontend's `live.js` `BOARDS` also lists,
   `BoardConfigurationTest` checks the two never drift apart (Workday is the
   one exception: `live.js` filters it out on purpose, so its boards are
   config-only).

Slice 2 is expected to add aggregator feeds (Adzuna, Jooble, Careerjet) as
further adapters following this same contract.

## The politeness and SSRF rules an adapter must not bypass

All enforced in `DefaultPoliteHttpClient`, not in any individual adapter:
host allow-list (derived from configured boards), DNS resolved and checked
before connecting (loopback/link-local/private/CGNAT ranges rejected),
redirects followed manually and re-checked on every hop, HTTPS only, a
response size cap, per-host rate limiting with exponential backoff and a
circuit breaker, and robots.txt honoured per host. See
[`seekfolio-api/README.md`](../../../../../../README.md)'s Security posture
section for the full list and the reasoning. No adapter may add its own HTTP
client or bypass any of this — it would reintroduce exactly the SSRF
surface the client exists to close.

## The normalizer's parity guarantee

`Normalizer` (plus `SalaryParser`, `CountryResolver`, `LocationClassifier`,
`HtmlToText`) is a deliberate, tested port of what the old `seekfolio-site/live.js`
did in the browser — `base()`, `safeUrl()`, `toText()`, `salaryFromText()` and
each source's own id/field logic. `NormalizerParityTest` runs the real
adapters against recorded fixtures and compares the result to golden output
*captured from the actual JavaScript* (`the retired tools/capture-goldens.mjs`), so a
behavior change here is caught immediately rather than discovered as "the new
backend shows different jobs than the old frontend did." Where the Java
normalizer does more than the JS did — other currencies and pay periods,
country-aware pay, Workday — those are additive and don't change any case the
JS already handled; `SalaryParserLegacyParityTest` fuzzes this specifically:
wherever the old JS regex would have found a salary, the new parser must
return the identical number, in USD, per year.
