// Finds which job boards exist for candidate companies and how many roles each has open.
// Usage: node tools/probe-boards.mjs [--existing]   (normally via `make probe-candidates`)
//
// Makes real, read-only GETs against three hard-coded provider LIST endpoints. It never
// follows redirects, never requests a URL taken from a response, and never prints or stores
// posting content: the report holds only company, provider, token, status, open and design.
import { readFileSync, mkdirSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const TOOLS_DIR = dirname(fileURLToPath(import.meta.url));
const CANDIDATES_FILE = join(TOOLS_DIR, "board-candidates.txt");
const APPLICATION_YML = join(TOOLS_DIR, "../seekfolio-api/src/main/resources/application.yml");
const REPORT_FILE = join(TOOLS_DIR, "out/probe-report.md");

export const USER_AGENT = "SeekFolio-probe/1.0 (+https://seekfolio.org)";
export const TIMEOUT_MS = 15_000;
export const MAX_BYTES = 5 * 1024 * 1024;
export const MIN_INTERVAL_MS = 1000;
const TOKEN_RE = /^[A-Za-z0-9_-]{1,64}$/;

// Copied exactly from seekfolio-api .../ingest/adapters/Payloads.java (DESIGN, NOT_DESIGN).
const DESIGN = /design/i;
const NOT_DESIGN =
  /engineer|instructional|learning design|recruiter|program manager|chip|silicon|asic|physical|mechanical|electrical/i;

function isObject(v) {
  return v !== null && typeof v === "object" && !Array.isArray(v);
}

// Hosts are fixed here; a token is only ever substituted after validation.
export const PROVIDERS = {
  greenhouse: {
    url: (t) => `https://boards-api.greenhouse.io/v1/boards/${t}/jobs`,
    list: (body) => (isObject(body) && Array.isArray(body.jobs) ? body.jobs : null),
    title: (p) => p?.title,
  },
  ashby: {
    url: (t) => `https://api.ashbyhq.com/posting-api/job-board/${t}`,
    list: (body) => (isObject(body) && Array.isArray(body.jobs) ? body.jobs : null),
    title: (p) => p?.title,
  },
  lever: {
    url: (t) => `https://api.lever.co/v0/postings/${t}?mode=json`,
    list: (body) => (Array.isArray(body) ? body : null),
    title: (p) => p?.text,
  },
};

/** Same rule as Payloads.isDesign: a null title is the text "null", which has no "design". */
export function isDesign(title) {
  const t = title == null ? "null" : String(title);
  return DESIGN.test(t) && !NOT_DESIGN.test(t);
}

export function isValidToken(token) {
  return typeof token === "string" && TOKEN_RE.test(token);
}

/** Up to 3 de-duplicated guesses: lowercase, spaces and punctuation removed, spaces to hyphens. */
export function tokenVariants(name) {
  const lower = name.trim().toLowerCase();
  const variants = [lower, lower.replace(/[^a-z0-9]/g, ""), lower.replace(/\s+/g, "-")];
  return [...new Set(variants.filter((v) => v.length > 0))];
}

export function parseCandidates(text) {
  return text
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter((l) => l !== "" && !l.startsWith("#"));
}

/** Pulls (provider, token, company) from the simple flow-mapping lines under `boards:`. */
export function parseExistingBoards(yml) {
  const boards = [];
  let inBoards = false;
  for (const line of yml.split(/\r?\n/)) {
    if (/^\s*boards:\s*$/.test(line)) {
      inBoards = true;
      continue;
    }
    if (!inBoards) continue;
    const m = line.match(/^\s*-\s*\{\s*provider:\s*([A-Za-z]+)\s*,\s*token:\s*([^,}\s]+)\s*,\s*company:\s*([^,}]+?)\s*[,}]/);
    if (m) boards.push({ provider: m[1].toLowerCase(), token: m[2], company: m[3] });
    else if (/^\s*\S/.test(line) && !/^\s*#/.test(line) && !/^\s*-/.test(line)) break;
  }
  return boards;
}

/** Reads at most `limit` bytes; returns null when the body is larger. */
async function readCapped(response, limit) {
  if (!response.body) {
    const text = await response.text();
    return Buffer.byteLength(text) > limit ? null : text;
  }
  const reader = response.body.getReader();
  const chunks = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > limit) {
      await reader.cancel().catch(() => {});
      return null;
    }
    chunks.push(value);
  }
  return Buffer.concat(chunks).toString("utf8");
}

/**
 * Turns one HTTP response into {status: "found"|"not-found"|"error", open, design, detail}.
 * Anything but a 200 with the right shape, or a 404, is "error" and never "not-found".
 */
export async function classify(provider, response, maxBytes = MAX_BYTES) {
  const p = PROVIDERS[provider];
  const error = (detail) => ({ status: "error", open: null, design: null, detail });
  if (response.status >= 300 && response.status < 400) return error(`redirect (HTTP ${response.status})`);
  if (response.redirected) return error("redirect");
  if (response.status === 404) return { status: "not-found", open: null, design: null, detail: "HTTP 404" };
  if (response.status !== 200) return error(`HTTP ${response.status}`);
  let text;
  try {
    text = await readCapped(response, maxBytes);
  } catch (e) {
    return error(`read failed (${e?.name ?? "Error"})`);
  }
  if (text === null) return error("response over 5 MB");
  let body;
  try {
    body = JSON.parse(text);
  } catch {
    return error("malformed JSON");
  }
  const postings = p.list(body);
  if (postings === null) return error("unexpected shape");
  const design = postings.filter((x) => isDesign(p.title(x))).length;
  return { status: "found", open: postings.length, design, detail: "HTTP 200" };
}

/** One GET to a hard-coded list endpoint; never throws. */
export async function probeOne(provider, token, fetchFn) {
  if (!isValidToken(token)) return { status: "skipped", open: null, design: null, detail: "invalid token" };
  let response;
  try {
    response = await fetchFn(PROVIDERS[provider].url(token), {
      method: "GET",
      redirect: "manual",
      headers: { "User-Agent": USER_AGENT, Accept: "application/json" },
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    return await classify(provider, response);
  } catch (e) {
    const detail = e?.name === "TimeoutError" ? "timeout" : `request failed (${e?.name ?? "Error"})`;
    return { status: "error", open: null, design: null, detail };
  } finally {
    // Release the connection when classify did not consume the body.
    response?.body?.cancel?.().catch?.(() => {});
  }
}

/** Wraps fetchFn so calls start at least `intervalMs` apart. */
export function rateLimited(
  fetchFn,
  { intervalMs = MIN_INTERVAL_MS, now = Date.now, sleep = (ms) => new Promise((r) => setTimeout(r, ms)) } = {},
) {
  let last = null;
  return async (...args) => {
    if (last !== null) {
      const wait = last + intervalMs - now();
      if (wait > 0) await sleep(wait);
    }
    last = now();
    return fetchFn(...args);
  };
}

/**
 * Probes each company: all providers for a variant, stopping at the first variant with a
 * board on any provider. Rows kept: found, error, skipped; a company with none gets one
 * "not-found" row.
 */
export async function probeCompanies(companies, fetchFn) {
  const rows = [];
  for (const company of companies) {
    const kept = [];
    let found = false;
    for (const token of tokenVariants(company)) {
      if (!isValidToken(token)) {
        kept.push({ company, provider: "-", token, status: "skipped", open: null, design: null, detail: "invalid token" });
        continue;
      }
      for (const provider of Object.keys(PROVIDERS)) {
        const r = await probeOne(provider, token, fetchFn);
        if (r.status !== "not-found") kept.push({ company, provider, token, ...r });
        if (r.status === "found") found = true;
      }
      if (found) break;
    }
    if (kept.length === 0) {
      kept.push({ company, provider: "-", token: "-", status: "not-found", open: null, design: null, detail: "" });
    }
    rows.push(...kept);
  }
  return rows;
}

export async function probeExisting(boards, fetchFn) {
  const rows = [];
  for (const b of boards) {
    const base = { company: b.company, provider: b.provider, token: b.token };
    if (!PROVIDERS[b.provider]) {
      rows.push({ ...base, status: "not-probed", open: null, design: null, detail: `${b.provider}: not probed` });
    } else {
      rows.push({ ...base, ...(await probeOne(b.provider, b.token, fetchFn)) });
    }
  }
  return rows;
}

const LABEL = { found: "found", "not-found": "not found", error: "ERROR", skipped: "skipped", "not-probed": "not probed" };

export function renderReport(rows) {
  const sorted = [...rows].sort((a, b) => (b.open ?? -1) - (a.open ?? -1));
  const cell = (v) => String(v ?? "").replace(/\|/g, "\\|");
  const lines = ["| company | provider | token | status | open | design |", "|---|---|---|---|---|---|"];
  for (const r of sorted) {
    const detailed = r.status !== "found" && r.status !== "not-found" && r.detail;
    const status = LABEL[r.status] + (detailed ? ` (${r.detail})` : "");
    lines.push(`| ${cell(r.company)} | ${cell(r.provider)} | ${cell(r.token)} | ${cell(status)} | ${r.open ?? ""} | ${r.design ?? ""} |`);
  }
  return lines.join("\n") + "\n";
}

async function main() {
  const fetchFn = rateLimited(globalThis.fetch);
  const rows = process.argv.includes("--existing")
    ? await probeExisting(parseExistingBoards(readFileSync(APPLICATION_YML, "utf8")), fetchFn)
    : await probeCompanies(parseCandidates(readFileSync(CANDIDATES_FILE, "utf8")), fetchFn);
  const report = renderReport(rows);
  mkdirSync(dirname(REPORT_FILE), { recursive: true });
  writeFileSync(REPORT_FILE, report);
  process.stdout.write(report);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  await main();
}
