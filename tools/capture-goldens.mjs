// Golden capture: runs every recorded payload in fixtures/raw/ through the REAL SOURCES
// functions in seekfolio-site/live.js and writes the resulting job objects to fixtures/golden/.
// The Java normalizer must reproduce these files exactly (see the ingestion plan, Task 5).
//
//   node tools/capture-goldens.mjs        (needs `npm ci --ignore-scripts` in tools/ first)
//
// Offline and deterministic: fetch is stubbed to serve fixtures/raw/, the clock is frozen, files
// are processed in sorted order and written with a fixed indent. Running it twice changes nothing.

import { readdir, readFile, writeFile, mkdir, rm } from "node:fs/promises";
import { fileURLToPath, pathToFileURL } from "node:url";
import path from "node:path";
import { JSDOM } from "jsdom";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const FIXTURES = path.join(ROOT, "seekfolio-api/src/test/resources/fixtures");
const RAW = path.join(FIXTURES, "raw");
const GOLDEN = path.join(FIXTURES, "golden");

// live.js reads the clock (a posting counts as "fresh" if under 24 hours old). Freeze it so the
// golden does not depend on when this runs. The hand-written edge-case fixtures are dated
// relative to this instant.
const FROZEN_NOW = Date.UTC(2026, 11, 19, 12, 0, 0);
Date.now = () => FROZEN_NOW;

// Browser globals that live.js and bubbles.js touch. They are installed here, before the import,
// so the frontend files stay untouched. bubbles.js starts an animation loop and registers
// pointer listeners at import time; neither is wanted here.
// jsdom (HTML5 parser, parse5) rather than a lighter shim: DOMParser must wrap fragments in
// html/head/body exactly as a browser does, or toText() would produce different text.
const { window } = new JSDOM("<!doctype html><html><body></body></html>");
globalThis.document = window.document;
globalThis.DOMParser = window.DOMParser;
globalThis.matchMedia = () => ({ matches: true });
globalThis.requestAnimationFrame = () => 0;

// fetch stub: map each URL live.js asks for to a file in fixtures/raw/. Every URL must map to a
// file that exists, except a Greenhouse job detail, which live.js tolerates losing (it uses
// Promise.allSettled), so a missing one answers 404 like the real service would for a closed job.
const unmapped = [];
const asJson = (text) => ({ ok: true, status: 200, json: async () => JSON.parse(text) });
const notFound = { ok: false, status: 404, json: async () => ({ error: "not found" }) };
globalThis.fetch = async (url) => {
  const u = new URL(url);
  let name = null;
  let m;
  if (u.host === "boards-api.greenhouse.io" && (m = u.pathname.match(/^\/v1\/boards\/([^/]+)\/jobs$/))) name = `greenhouse-${m[1]}-list.json`;
  else if (u.host === "boards-api.greenhouse.io" && (m = u.pathname.match(/^\/v1\/boards\/([^/]+)\/jobs\/(\d+)$/))) name = `greenhouse-${m[1]}-job-${m[2]}.json`;
  else if (u.host === "api.ashbyhq.com" && (m = u.pathname.match(/^\/posting-api\/job-board\/([^/]+)$/))) name = `ashby-${m[1]}.json`;
  else if (u.host === "api.lever.co" && (m = u.pathname.match(/^\/v0\/postings\/([^/]+)$/))) name = `lever-${m[1]}.json`;
  if (!name) { unmapped.push(String(url)); throw new Error(`no fixture mapping for ${url}`); }
  try { return asJson(await readFile(path.join(RAW, name), "utf8")); }
  catch (e) {
    if (e.code === "ENOENT" && name.includes("-job-")) return notFound;
    unmapped.push(String(url)); throw e;
  }
};

// Import after the shims are in place. SOURCES is exported from live.js for this script (the
// export is removed again together with SOURCES when the Java backend replaces it).
const { SOURCES, BOARDS } = await import(pathToFileURL(path.join(ROOT, "seekfolio-site/live.js")).href);

// The browser computes `foreign` at fit time (live.js: `(job.foreign || ABROAD.test(loc)) && !US.test(loc)`),
// so SOURCES output does not carry it. Load the real ABROAD and US literals out of live.js's own
// source text so the golden uses the frontend's regexes, never a copy that could drift.
const liveSource = await readFile(path.join(ROOT, "seekfolio-site/live.js"), "utf8");
const literal = (name) => {
  const m = liveSource.match(new RegExp(`^const ${name} = (/.+/[a-z]*);$`, "m"));
  if (!m) throw new Error(`live.js: could not find the \`const ${name} = /.../;\` literal`);
  return new Function("return " + m[1])();
};
const ABROAD = literal("ABROAD");
const US = literal("US");
const foreignOf = (loc) => ABROAD.test(loc) && !US.test(loc);
const companyOf = (src, token) => BOARDS.find((b) => b[0] === src && b[1] === token)?.[2] ?? token;

// One board per raw file: greenhouse-<token>-list.json, ashby-<token>.json, lever-<token>.json.
const files = (await readdir(RAW)).filter((f) => f.endsWith(".json")).sort();
const boards = [];
for (const f of files) {
  let m;
  if (f.startsWith("workday-")) continue; // live.js has no Workday source in the browser: no golden
  if ((m = f.match(/^greenhouse-(.+)-list\.json$/))) boards.push(["greenhouse", m[1]]);
  else if ((m = f.match(/^(ashby|lever)-(.+)\.json$/))) boards.push([m[1], m[2]]);
  else if (!/^greenhouse-.+-job-\d+\.json$/.test(f)) throw new Error(`unrecognised raw fixture: ${f}`);
}

// The board list the Java configuration must match (seekfolio.ingest.boards in application.yml;
// a test compares them). BOARDS is already filtered the way live.js filters it (Workday removed).
await writeFile(path.join(FIXTURES, "boards.json"),
  JSON.stringify(BOARDS.map(([provider, token, company]) => ({ provider, token, company })), null, 2) + "\n");

await rm(GOLDEN, { recursive: true, force: true });
await mkdir(GOLDEN, { recursive: true });
for (const [src, token] of boards) {
  const jobs = (await SOURCES[src](token, companyOf(src, token)))
    .map((j) => ({ ...j, foreign: foreignOf(j.location) }));
  await writeFile(path.join(GOLDEN, `normalized-${src}-${token}.json`), JSON.stringify(jobs, null, 2) + "\n");
  console.log(`${src}-${token}: ${jobs.length} job(s)`);
}
if (unmapped.length) throw new Error(`unmapped fetches: ${unmapped.join(", ")}`);
