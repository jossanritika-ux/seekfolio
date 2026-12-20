// Unit tests for tools/probe-boards.mjs. No real network: every fetch is an injected fake.
// Run with: node --test tools/probe-boards.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import {
  tokenVariants, isValidToken, isDesign, parseCandidates, parseExistingBoards, classify,
  probeOne, probeCompanies, probeExisting, rateLimited, renderReport, USER_AGENT,
} from "./probe-boards.mjs";

const json = (body, status = 200) => new Response(JSON.stringify(body), { status });

test("tokenVariants: lowercase, stripped, hyphenated, de-duplicated", () => {
  assert.deepEqual(tokenVariants("Scale AI"), ["scale ai", "scaleai", "scale-ai"]);
  assert.deepEqual(tokenVariants("Robinhood"), ["robinhood"]);
  assert.deepEqual(tokenVariants("  Pager-Duty "), ["pager-duty", "pagerduty"]);
});

test("isValidToken accepts safe tokens and rejects the rest", () => {
  for (const ok of ["figma", "scale-ai", "A_b-9", "x".repeat(64)]) assert.equal(isValidToken(ok), true, ok);
  for (const bad of ["", "scale ai", "a/b", "a.b", "a?b", "../x", "x".repeat(65), null, undefined]) {
    assert.equal(isValidToken(bad), false, String(bad));
  }
});

test("isDesign copies the crawler rule", () => {
  assert.equal(isDesign("Product Designer"), true);
  assert.equal(isDesign("Senior Design Lead"), true);
  assert.equal(isDesign("Silicon Design Engineer"), false);
  assert.equal(isDesign("Learning Design Manager"), false);
  assert.equal(isDesign("Account Executive"), false);
  assert.equal(isDesign(null), false);
});

test("parseCandidates skips comments and blank lines", () => {
  assert.deepEqual(parseCandidates("# header\n\nRobinhood\n  Scale AI  \r\n   \n#x\nOkta\n"), ["Robinhood", "Scale AI", "Okta"]);
});

test("parseExistingBoards reads simple lines and keeps workday entries for skipping", () => {
  const yml = [
    "seekfolio:",
    "  ingest:",
    "    boards:",
    "      - {provider: greenhouse, token: figma, company: Figma}",
    "      # comment",
    "      - {provider: ashby, token: linear, company: Linear}",
    "      - {provider: workday, token: expedia, company: Expedia, workday: {host: expedia.wd108, tenant: expedia, site: search}}",
    "    http:",
    "      - {provider: lever, token: nope, company: Nope}",
  ].join("\n");
  assert.deepEqual(parseExistingBoards(yml), [
    { provider: "greenhouse", token: "figma", company: "Figma" },
    { provider: "ashby", token: "linear", company: "Linear" },
    { provider: "workday", token: "expedia", company: "Expedia" },
  ]);
});

test("classify: 200 with the right shape counts open and design", async () => {
  const gh = await classify("greenhouse", json({ jobs: [{ title: "Product Designer" }, { title: "Silicon Design Engineer" }, { title: "Chef" }] }));
  assert.deepEqual(gh, { status: "found", open: 3, design: 1, detail: "HTTP 200" });
  const ashby = await classify("ashby", json({ jobs: [{ title: "Design Lead" }] }));
  assert.equal(ashby.open, 1);
  assert.equal(ashby.design, 1);
  const lever = await classify("lever", json([{ text: "UX Design Manager" }, { text: "Cook" }]));
  assert.equal(lever.status, "found");
  assert.equal(lever.design, 1);
});

test("classify: an empty board exists with 0 open", async () => {
  assert.equal((await classify("greenhouse", json({ jobs: [] }))).open, 0);
  assert.equal((await classify("lever", json([]))).status, "found");
});

test("classify: 404 is not-found; 429, 5xx and redirects are errors", async () => {
  assert.equal((await classify("lever", new Response("", { status: 404 }))).status, "not-found");
  for (const status of [429, 500, 503, 403]) {
    const r = await classify("greenhouse", new Response("", { status }));
    assert.equal(r.status, "error", String(status));
    assert.match(r.detail, new RegExp(String(status)));
  }
  const redirect = await classify("ashby", new Response(null, { status: 302, headers: { location: "https://elsewhere.example/" } }));
  assert.equal(redirect.status, "error");
  assert.match(redirect.detail, /redirect/);
});

test("classify: wrong shape and malformed JSON are errors", async () => {
  assert.equal((await classify("greenhouse", json([]))).status, "error");
  assert.equal((await classify("lever", json({ jobs: [] }))).status, "error");
  assert.equal((await classify("ashby", json({ nope: 1 }))).status, "error");
  const bad = await classify("greenhouse", new Response("<html>", { status: 200 }));
  assert.deepEqual([bad.status, bad.detail], ["error", "malformed JSON"]);
});

test("classify: a body over the cap is an error", async () => {
  const big = new Response(JSON.stringify({ jobs: [], pad: "x".repeat(2000) }), { status: 200 });
  const r = await classify("greenhouse", big, 1000);
  assert.deepEqual([r.status, r.detail], ["error", "response over 5 MB"]);
});

test("probeOne: requests the hard-coded URL with redirect manual and the User-Agent", async () => {
  const calls = [];
  const fetchFn = async (url, init) => (calls.push({ url, init }), json({ jobs: [] }));
  await probeOne("greenhouse", "figma", fetchFn);
  await probeOne("ashby", "linear", fetchFn);
  await probeOne("lever", "spotify", fetchFn);
  assert.deepEqual(calls.map((c) => c.url), [
    "https://boards-api.greenhouse.io/v1/boards/figma/jobs",
    "https://api.ashbyhq.com/posting-api/job-board/linear",
    "https://api.lever.co/v0/postings/spotify?mode=json",
  ]);
  for (const c of calls) {
    assert.equal(c.init.redirect, "manual");
    assert.equal(c.init.headers["User-Agent"], USER_AGENT);
    assert.ok(c.init.signal);
  }
});

test("probeOne: invalid token is skipped without a request; network failure and timeout are errors", async () => {
  let n = 0;
  const counting = async () => (n++, json({ jobs: [] }));
  assert.equal((await probeOne("greenhouse", "a b", counting)).status, "skipped");
  assert.equal(n, 0);
  const boom = async () => { throw new TypeError("fetch failed"); };
  assert.equal((await probeOne("lever", "x", boom)).status, "error");
  const timeout = async () => { throw new DOMException("timed out", "TimeoutError"); };
  assert.equal((await probeOne("lever", "x", timeout)).detail, "timeout");
});

test("probeCompanies: stops at the first variant with a board, probing all providers for it", async () => {
  const urls = [];
  const fetchFn = async (url) => {
    urls.push(url);
    if (url.includes("/boards/scaleai/")) return json({ jobs: [{ title: "Designer" }] });
    return new Response("", { status: 404 });
  };
  const rows = await probeCompanies(["Scale AI"], fetchFn);
  assert.equal(urls.length, 3); // "scale ai" is invalid (skipped), "scaleai" hits on one provider, "scale-ai" never tried
  assert.ok(!urls.some((u) => u.includes("scale-ai")));
  assert.deepEqual(rows.filter((r) => r.status === "found").map((r) => [r.provider, r.token, r.open, r.design]), [["greenhouse", "scaleai", 1, 1]]);
  assert.ok(rows.some((r) => r.status === "skipped" && r.token === "scale ai"));
});

test("probeCompanies: errors are reported as errors, a clean miss as not-found", async () => {
  const rows = await probeCompanies(["Okta", "Zzz"], async (url) => new Response("", { status: url.includes("/okta") ? 429 : 404 }));
  const okta = rows.filter((r) => r.company === "Okta");
  assert.equal(okta.length, 3);
  assert.ok(okta.every((r) => r.status === "error"));
  assert.deepEqual(rows.filter((r) => r.company === "Zzz").map((r) => r.status), ["not-found"]);
});

test("probeExisting: probes known providers and lists workday as not probed", async () => {
  const urls = [];
  const rows = await probeExisting(
    [{ provider: "greenhouse", token: "figma", company: "Figma" }, { provider: "workday", token: "expedia", company: "Expedia" }],
    async (url) => (urls.push(url), json({ jobs: [{ title: "Design Manager" }] })),
  );
  assert.equal(urls.length, 1);
  assert.equal(rows[0].open, 1);
  assert.equal(rows[1].status, "not-probed");
  assert.match(renderReport(rows), /workday: not probed/);
});

test("rateLimited spaces calls at least the interval apart", async () => {
  let clock = 0;
  const sleeps = [];
  const f = rateLimited(async () => "ok", { intervalMs: 1000, now: () => clock, sleep: async (ms) => { sleeps.push(ms); clock += ms; } });
  await f();
  clock += 300;
  await f();
  await f();
  assert.deepEqual(sleeps, [700, 1000]);
});

test("renderReport sorts by open descending and holds no posting text", () => {
  const out = renderReport([
    { company: "A", provider: "lever", token: "a", status: "found", open: 2, design: 0, detail: "HTTP 200" },
    { company: "B", provider: "greenhouse", token: "b", status: "found", open: 9, design: 3, detail: "HTTP 200" },
    { company: "C", provider: "ashby", token: "c", status: "error", open: null, design: null, detail: "HTTP 429" },
  ]);
  const lines = out.trim().split("\n");
  assert.match(lines[2], /^\| B /);
  assert.match(lines[3], /^\| A /);
  assert.match(lines[4], /ERROR \(HTTP 429\)/);
});
