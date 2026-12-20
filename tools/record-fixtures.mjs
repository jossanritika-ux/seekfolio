// Records real job-board payloads into seekfolio-api/src/test/resources/fixtures/raw/.
// Run by hand and rarely: `make record-fixtures`. It talks to third parties' servers, so it
// is sequential, identifies itself, pauses between requests and never retries.
//
// Large lists are cut to the first KEEP postings (in the board's own order) whose title
// passes the same isDesign test as live.js. Nothing else is touched: every kept posting and
// every other key of the response is saved verbatim, and the JSON stays valid.
//
// TLS is verified as normal. On a TLS-intercepting network set NODE_EXTRA_CA_CERTS to the
// proxy's root certificate (see README, "Fixtures and goldens").

import { mkdir, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import path from "node:path";

const RAW = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../seekfolio-api/src/test/resources/fixtures/raw");
const UA = "SeekFolio-fixture-recorder/1.0 (one-off test-fixture capture; sequential, no retries)";
const PAUSE_MS = 2000;
const KEEP = 5;

// Copied from live.js so the choice of postings matches what the app would keep.
const isDesign = (t) => /design/i.test(t) && !/engineer|instructional|learning design|recruiter|program manager|chip|silicon|asic|physical|mechanical|electrical/i.test(t);

const get = async (url) => {
  const r = await fetch(url, { headers: { "User-Agent": UA, Accept: "application/json" } });
  if (!r.ok) throw new Error(`${r.status} ${url}`);
  const body = await r.json();
  await new Promise((ok) => setTimeout(ok, PAUSE_MS));
  return body;
};
const save = (name, json) => writeFile(path.join(RAW, name), JSON.stringify(json, null, 2) + "\n");
const firstDesign = (arr, title, n) => arr.filter((x) => isDesign(title(x))).slice(0, n);

await mkdir(RAW, { recursive: true });

// Greenhouse: board list (cut to 2 postings) plus the detail of each, as live.js asks for it.
const GH = "https://boards-api.greenhouse.io/v1/boards/figma/jobs";
const ghList = await get(GH);
ghList.jobs = firstDesign(ghList.jobs, (j) => j.title, 2);
await save("greenhouse-figma-list.json", ghList);
for (const j of ghList.jobs) await save(`greenhouse-figma-job-${j.id}.json`, await get(`${GH}/${j.id}?pay_transparency=true`));

// Ashby: one board, cut to KEEP postings.
const ash = await get("https://api.ashbyhq.com/posting-api/job-board/linear");
ash.jobs = firstDesign(ash.jobs, (j) => j.title, KEEP);
await save("ashby-linear.json", ash);

// Lever: a large real board cut to KEEP postings.
await save("lever-palantir.json", firstDesign(await get("https://api.lever.co/v0/postings/palantir?mode=json"), (j) => j.text, KEEP));

console.log("recorded into", RAW);
