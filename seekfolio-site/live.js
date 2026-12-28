// Live jobs: real postings from public company job boards (no key, read-only).
// Nothing about the user is sent. Postings are treated as untrusted text and always escaped.
// Contacts appear only when you ask, from Hunter (verified only). SeekFolio never submits applications.

import { api } from "./api.js";
import { SKILL_PATTERNS, builtInSkill, customSkillRe } from "./skill-patterns.js";
import { placeOk, countryOptions, regionOptions, cityOptions, plainHostname, age, isDesign, matchesTitle } from "./job-fields.js";
import { recentIn } from "./today-ladder.js";
import { passesDealBreakers, dealBreakersOn, dealBreakerLine } from "./deal-breakers.js";

export const BOARDS = [
  ["greenhouse", "figma", "Figma"], ["greenhouse", "airbnb", "Airbnb"], ["greenhouse", "duolingo", "Duolingo"],
  ["greenhouse", "asana", "Asana"], ["greenhouse", "pinterest", "Pinterest"], ["greenhouse", "reddit", "Reddit"],
  ["ashby", "linear", "Linear"], ["ashby", "ramp", "Ramp"], ["ashby", "notion", "Notion"], ["lever", "spotify", "Spotify"],
  ["workday", "salesforce", "Salesforce"], ["workday", "expedia", "Expedia"],
  ["greenhouse", "stripe", "Stripe"], ["greenhouse", "databricks", "Databricks"], ["greenhouse", "cloudflare", "Cloudflare"], ["greenhouse", "discord", "Discord"], ["greenhouse", "instacart", "Instacart"], ["greenhouse", "lyft", "Lyft"], ["greenhouse", "dropbox", "Dropbox"], ["greenhouse", "gitlab", "GitLab"], ["greenhouse", "coinbase", "Coinbase"], ["greenhouse", "anthropic", "Anthropic"], ["greenhouse", "datadog", "Datadog"], ["greenhouse", "mongodb", "MongoDB"],
].filter((b) => b[0] !== "workday"); // public demo: Workday boards need a server, so they are left out

export const DOMAINS = { Figma: "figma.com", Airbnb: "airbnb.com", Duolingo: "duolingo.com", Asana: "asana.com", Pinterest: "pinterest.com", Reddit: "reddit.com", Linear: "linear.app", Ramp: "ramp.com", Notion: "notion.so", Spotify: "spotify.com", Salesforce: "salesforce.com", Stripe: "stripe.com", Databricks: "databricks.com", Cloudflare: "cloudflare.com", Discord: "discord.com", Instacart: "instacart.com", Lyft: "lyft.com", Dropbox: "dropbox.com", GitLab: "gitlab.com", Coinbase: "coinbase.com", Anthropic: "anthropic.com", Datadog: "datadoghq.com", MongoDB: "mongodb.com", Expedia: "expediagroup.com" };

export { matchesTitle };

const money = (n) => "$" + Math.round(n / 1000) + "k";

// Pay formatting for the API's additive `pay` field: {min, max, currency, period}. Falls back to
// the legacy USD-yearly `salary` field, then to "Salary not stated". Exported for unit tests.
const CURRENCY_PREFIX = { USD: "$", CAD: "C$", AUD: "A$", GBP: "£", EUR: "€", INR: "₹" };
const currencyPrefix = (currency) => CURRENCY_PREFIX[currency] || `${currency} `;
const PERIOD_SUFFIX = { HOUR: "/hr", DAY: "/day", WEEK: "/wk", MONTH: "/mo", YEAR: "", UNSPECIFIED: "" };
const RAW_PERIODS = new Set(["HOUR", "DAY", "WEEK"]);

// Thousands-separated, 2 decimals only when the amount has a fractional part.
const rawAmount = (n) => {
  const hasFraction = Math.round(n * 100) % 100 !== 0;
  return new Intl.NumberFormat("en-US", hasFraction ? { minimumFractionDigits: 2, maximumFractionDigits: 2 } : {}).format(n);
};

// 1-2 significant decimals, trailing ".0"/zeros dropped: 1.2, 1.5, 1 (not 1.0).
const trimDecimals = (n) => n.toFixed(2).replace(/0+$/, "").replace(/\.$/, "");
// Integers, or 1 decimal if not a whole number: 18, 18.5.
const lakhDecimal = (n) => (Number.isInteger(n) ? String(n) : n.toFixed(1));

// INR lakh/crore: the unit is picked from the larger amount (max) and applied to both.
function inrScaled(min, max, period) {
  const CRORE = 1e7, LAKH = 1e5;
  if (max >= CRORE) {
    const range = `${trimDecimals(min / CRORE)}–${trimDecimals(max / CRORE)}`;
    return period === "YEAR" ? `₹${range} Cr` : `₹${range}Cr`;
  }
  const range = `${lakhDecimal(min / LAKH)}–${lakhDecimal(max / LAKH)}`;
  return period === "YEAR" ? `₹${range} LPA` : `₹${range}L`;
}

function formatPay({ min, max, currency, period }) {
  const suffix = PERIOD_SUFFIX[period] || "";
  if (currency === "INR") {
    if (period === "YEAR" || period === "UNSPECIFIED") return inrScaled(min, max, period);
    // A monthly/weekly/daily/hourly rupee figure is stated and read in plain rupees, no
    // lakh/crore scaling. One ₹ for the whole range, as R3's own worked example shows.
    return `₹${rawAmount(min)}–${rawAmount(max)}${suffix}`;
  }
  const prefix = currencyPrefix(currency);
  if (RAW_PERIODS.has(period)) return `${prefix}${rawAmount(min)}–${prefix}${rawAmount(max)}${suffix}`;
  const kMin = Math.round(min / 1000), kMax = Math.round(max / 1000);
  if (kMin === 0 || kMax === 0) return `${prefix}${rawAmount(min)}–${prefix}${rawAmount(max)}${suffix}`; // a small amount under an UNSPECIFIED period with no plausibility floor
  return `${prefix}${kMin}k–${prefix}${kMax}k${suffix}`;
}

export function pay(j) {
  if (j.pay) return formatPay(j.pay);
  if (j.salary) return `${money(j.salary.min)}–${money(j.salary.max)}`;
  return "Salary not stated";
}

const getJson = (url) => api.get(url);

/* ---------- Fit rules: "fit", "miss" or "unknown" (not stated). Never guessed. ---------- */
export function fitFor(job, S, sponsorNeeded, text) {
  const rules = [], add = (name, state, detail) => rules.push({ name, state, detail });
  const t = job.title.toLowerCase();
  const level = /\b(staff|principal)\b/.test(t) ? "Staff" : /\b(senior|sr\.?|lead)\b/.test(t) ? "Senior" : /\b(junior|jr\.?|intern|associate|new grad|early career)\b/.test(t) ? "Entry" : null;
  add("Level", !level ? "unknown" : level === S.level ? "fit" : "miss", level ? `Title says ${level}` : "Level not stated in the title");

  const sig = signalsOf(job), years = sig.yearsRequired;
  const mine = parseInt(S.exp, 10);
  add("Experience", years == null ? "unknown" : years <= mine ? "fit" : "miss", years != null ? `Asks for ${years}+ years` : "Years not stated");

  const where = `${job.location} ${job.workplace}`.toLowerCase();
  const remote = /remote/.test(where), hybrid = /hybrid/.test(where), onsite = /on-?site/.test(where);
  let loc = "unknown";
  if (S.loc === "Remote only") loc = remote ? "fit" : hybrid || onsite ? "miss" : "unknown";
  else if (S.loc === "Remote or hybrid") loc = remote || hybrid ? "fit" : onsite ? "miss" : "unknown";
  else if (S.loc === "Hybrid") loc = hybrid ? "fit" : remote || onsite ? "miss" : "unknown";
  else loc = onsite ? "fit" : remote ? "miss" : "unknown";
  add("Location", loc, [job.location, job.workplace].filter(Boolean).join(" · ") || "Location not stated");

  const floor = parseInt(S.salary.replace(/\D/g, ""), 10);
  add("Salary floor", !job.salary ? "unknown" : job.salary.max >= floor ? "fit" : "miss", job.salary ? `${money(job.salary.min)}–${money(job.salary.max)}` : "Salary not stated");

  // A skill the user added is looked for in the posting's text once its page has loaded it; until then only in the title.
  const must = Object.keys(S.skills).filter((k) => S.skills[k]);
  const hay = typeof text === "string" ? `${job.title}\n${text}` : null;
  const named = (k) => { const b = builtInSkill(k); if (b) return sig.skills.includes(b); const yes = customSkillRe(k).test(hay ?? job.title); return yes || hay === null ? yes || null : false; };
  const found = must.map((k) => [k, named(k)]), absent = found.filter(([, v]) => v === false).map(([k]) => k), unread = found.filter(([, v]) => v === null).map(([k]) => k);
  add("Must-have skills", absent.length ? "miss" : unread.length ? "unknown" : "fit", absent.length ? `${absent.join(", ")} not mentioned` : unread.length ? `${unread.join(", ")}: open the posting to check` : must.length ? `Mentions ${must.join(", ")}` : "None selected");

  if (sponsorNeeded) {
    const no = sig.sponsorship === "no", yes = sig.sponsorship === "yes";
    add("Work authorization", no ? "miss" : yes ? "fit" : "unknown", no ? "Posting says no sponsorship" : yes ? "Posting offers sponsorship" : "Sponsorship not stated");
  }
  return { rules, fit: rules.filter((r) => r.state === "fit").length, miss: rules.filter((r) => r.state === "miss").length, unknown: rules.filter((r) => r.state === "unknown").length };
}

export const skillsIn = (text) => SKILL_PATTERNS.filter(([, re]) => re.test(text)).map(([n]) => n);

// The API sends what the fit rules read from a posting's text as `signals` ({yearsRequired, skills, sponsorship}),
// so the list does not carry the text. A job that has only `text` (saved before the API changed) gets them from the same patterns.
export function textSignals(text) {
  const exp = text.match(/(\d{1,2})\s*(?:\+|(?:-|–|to)\s*\d{1,2}\+?)?\s*years?(?:['’])?\s*(?:of)?\s*[^.\n]{0,40}?(?:experience|design)/i);
  const no = /(unable|not able|not eligible|do(es)? not|don['’]t|cannot|can['’]t|will not|won['’]t|no)\b[^.\n]{0,60}sponsor|without[^.\n]{0,40}sponsorship/i.test(text);
  const yes = !no && /sponsorship (is )?(available|offered)|we (do |will |can )?sponsor\b|visa sponsorship:?\s*yes/i.test(text);
  return { yearsRequired: exp ? +exp[1] : null, skills: skillsIn(text), sponsorship: no ? "no" : yes ? "yes" : null };
}
export const signalsOf = (job) => job.signals || (typeof job.text === "string" ? textSignals(job.text) : { yearsRequired: null, skills: [], sponsorship: null });
export const skillsOf = (job) => signalsOf(job).skills;

// Only http(s) becomes a link. Escaping keeps a URL from breaking out of the attribute, but it does not stop
// `javascript:` or `data:` from running when the link is clicked, so a URL that came from somewhere else —
// a Hunter source, a posting's apply link — is checked for its scheme before it is rendered at all.
export const httpUrl = (u) => typeof u === "string" && /^https?:\/\//i.test(u);

/** The "Source n" links under a Hunter contact; a source that is not an http(s) URL is left out. */
export function sourceLinks(esc, sources) {
  return (Array.isArray(sources) ? sources : []).filter(httpUrl)
    .map((u, i) => `<a class="link t-body-14" style="margin-right:12px" target="_blank" rel="noopener noreferrer" href="${esc(u)}">Source ${i + 1} ↗</a>`)
    .join("");
}

/* ---------- Screens and actions ---------- */
export function createLive(h) {
  const { esc, btn, mono, select } = h;
  // Hunter results stay in memory only: real people's emails are never saved in the browser.
  const TEAMS = {};
  const PROBLEMS = { no_key: "Add your Hunter API key to use this. See README, “Hunter”.", bad_key: "Hunter rejected the API key. Check it in your .env file.", quota: "Your Hunter searches for this period are used up.", rate_limit: "Hunter says too many requests. Wait a moment and try again.", no_server: "Email lookups are switched off for now. The walkthrough video shows how they work." };
  // The site has no email lookups: the API keeps Hunter off (seekfolio.contacts.enabled=false) and findTeam below
  // never calls it. A signed-in account is not offered a button that cannot work; the sample data keeps it.
  const CONTACTS_ON = false;

  async function findTeam(domain) {
    TEAMS[domain] = { status: "loading" }; h.render();
    try {
      const r = { ok: false, json: async () => ({ error: "no_server" }) }; // email lookups are off (CONTACTS_ON)
      const d = await r.json().catch(() => ({ error: "no_server" }));
      TEAMS[domain] = r.ok ? { status: "ready", ...d } : { status: "error", error: d.error };
    } catch { TEAMS[domain] = { status: "error", error: "no_server" }; }
    h.render();
  }

  function teamBlock(j) {
    if (!CONTACTS_ON && h.paged?.()) return "";
    const domain = plainHostname(j.logoDomain) || DOMAINS[j.company]; if (!domain) return "";
    const t = TEAMS[domain];
    let body;
    if (!t) body = `<p class="t-body-14 muted" style="margin-top:8px">Looks up verified design and recruiting emails at ${domain}. Uses one Hunter search if it finds anyone.</p><div style="margin-top:12px">${btn("Find verified emails", { a: "livehunter", v: domain })}</div>`;
    else if (t.status === "loading") body = `<p class="t-body-14 muted" style="margin-top:8px" role="status">Checking Hunter…</p>`;
    else if (t.status === "error") body = `<p class="t-body-14" style="margin-top:8px">${PROBLEMS[t.error] || "Couldn’t reach Hunter. Try again."}</p><div style="margin-top:12px">${btn("Try again", { a: "livehunter", v: domain })}</div>`;
    else if (!t.people.length) body = `<p class="t-body-14 muted" style="margin-top:8px">Hunter has no verified design or recruiting emails for ${domain}. Nothing is guessed.</p>`;
    else body = `${t.test ? `<div class="banner warn" style="margin-top:8px"><span class="t-body-14">Hunter test key: these are dummy results.</span></div>` : ""}${t.people.map((p) => `<div class="person">${`${h.ava({ ini: (p.name || p.email).slice(0, 2).toUpperCase() })}`}<div class="grow"><div class="t-heading-16">${esc(p.name || "Name not listed")}</div><div class="t-body-14 muted">${esc(p.position || "Title not listed")}</div><div class="t-body-14" style="overflow-wrap:anywhere">${esc(p.email)}</div><div class="eyebrow verified" style="margin-top:4px">✓ Verified · Hunter ${Number(p.confidence) || 0}%${p.checked ? ` · checked ${esc(p.checked)}` : ""}</div>${sourceLinks(esc, p.sources)}</div>${btn("Copy email", { a: "livecopy", v: p.email })}</div>`).join("")}<p class="t-body-14 muted" style="margin-top:8px">From Hunter, company-wide: they may not be hiring for this role. Nothing is sent from here.</p>`;
    return `<div class="strip"><div class="eyebrow">Hiring contacts · Hunter</div>${body}</div>`;
  }
  // Always offered: with nobody listed yet, the People page still has the LinkedIn searches for this company.
  function knowBlock(j) {
    const w = h.way(j), all = [...w.know, ...w.team];
    const line = [w.know.length ? `You know ${w.know.length === 1 ? w.know[0].name : w.know.length + " people"}` : "", w.team.length ? `${w.team.length} on the hiring team` : ""].filter(Boolean).join(" · ") || `Search LinkedIn for people at ${j.company}`;
    return `<div class="strip"><div class="eyebrow">Your way in</div><div class="row wrap-row" style="gap:16px;margin-top:8px">${all.length ? `<span class="row" style="gap:0">${all.slice(0, 3).map(h.ava).join("")}</span>` : ""}<span class="grow t-body-14">${esc(line)}</span>${btn(all.length ? `Reach out · ${all.length}` : "Find people", { a: "people", id: j.id })}</div></div>`;
  }
  const L = { status: "idle", jobs: [], failed: [], at: null, boardCount: null, page: 1, filters: "" };
  const PER_PAGE = 10;
  // The Jobs page asks the server for one filtered page. A server without that endpoint (404) leaves `on` false,
  // and the page filters the whole list itself, as it used to.
  const R = { on: true, key: null, query: "", status: "idle", total: 0, jobs: [], seen: {}, timer: 0, places: null };

  async function load() {
    if (L.status === "loading") return;
    L.status = "loading"; L.failed = []; h.render();
    try {
      const { jobs, failedSources, fetchedAt, boardCount } = await getJson("/api/jobs");
      L.jobs = jobs; L.boardCount = Number.isInteger(boardCount) ? boardCount : null; L.failed = failedSources; L.at = fetchedAt ? new Date(fetchedAt) : null;
      L.status = L.jobs.length ? "ready" : "error";
    } catch { L.status = "error"; }
    h.render();
  }
  const ensure = () => { if (L.status === "idle") setTimeout(load, 0); };

  // The API's board count; an API without it gives the number of companies among the loaded jobs.
  const boards = () => L.boardCount ?? new Set(L.jobs.map((j) => j.company)).size;

  // The posting's text is not in the list: it is fetched when its page opens and kept in memory per id.
  const TEXTS = {};
  async function fetchText(id) {
    try {
      const d = await getJson("/api/jobs/" + encodeURIComponent(id));
      if (typeof d.text !== "string") throw new Error("no text");
      TEXTS[id] = { status: "ready", text: d.text };
    } catch { TEXTS[id] = { status: "error" }; }
    h.render();
  }
  const textFor = (j) => (typeof j.text === "string" ? j.text : TEXTS[j.id]?.status === "ready" ? TEXTS[j.id].text : undefined);
  function postingText(j) {
    const t = textFor(j);
    if (t !== undefined) return `<div class="live-text t-body-15">${esc(t)}</div>`;
    if (!TEXTS[j.id]) { TEXTS[j.id] = { status: "loading" }; setTimeout(() => fetchText(j.id), 0); }
    if (TEXTS[j.id].status === "error") return `<p class="t-body-14" style="margin-top:16px">Could not load the posting.${/^https?:\/\//i.test(j.url || "") ? ` <a class="link" target="_blank" rel="noopener noreferrer" href="${esc(j.url)}">Open the original posting ↗</a>` : ""}</p>`;
    return `<p class="t-body-14 muted" style="margin-top:16px" role="status">Loading the posting…</p>`;
  }

  const find = (id) => L.jobs.find((j) => j.id === id) || R.seen[id] || h.S().liveSaved[id];

  // Signed in against the real server, unless it turned out not to have the endpoint.
  const serverSide = () => R.on && !!h.paged?.();
  const number = (text) => { const n = parseInt(text, 10); return Number.isNaN(n) ? null : n; };
  const chosen = (map) => Object.keys(map).filter((k) => map[k]);
  const searchBody = (S) => ({
    titles: chosen(S.titles), q: S.query.trim(), country: S.country, region: S.region, city: S.city,
    sort: S.liveSort === "Most rules fit" ? "fit" : "newest", page: L.page, pageSize: PER_PAGE,
    hidden: Object.keys(S.jobState).filter((id) => S.jobState[id] === "hidden"),
    rules: { level: S.level, years: number(S.exp), location: S.loc, salaryFloor: number(S.salary.replace(/\D/g, "")), skills: chosen(S.skills), sponsorNeeded: !!h.visaOn(),
      hideOnsite: !!S.moreRules?.onsite, hideNoSalary: !!S.moreRules?.nosalary, hideAgencies: !!S.moreRules?.agency },
  });

  // Asks for the page when what is asked for has changed. Typing in the search box waits for a pause.
  function wantPage(S) {
    const body = searchBody(S), key = JSON.stringify(body);
    if (key === R.key) return;
    const typing = R.key !== null && body.q !== R.query;
    R.key = key; R.query = body.q; R.status = "loading";
    clearTimeout(R.timer);
    R.timer = setTimeout(() => fetchPage(body, key), typing ? 300 : 0);
  }

  async function fetchPage(body, key) {
    try {
      const d = await api.send("POST", "/api/jobs/search", body);
      if (key !== R.key) return; // a newer choice is already on its way
      R.jobs = d.jobs; R.total = d.total; R.status = "ready";
      for (const j of d.jobs) R.seen[j.id] = j;
      L.boardCount = Number.isInteger(d.boardCount) ? d.boardCount : null; L.failed = d.failedSources || []; L.at = d.fetchedAt ? new Date(d.fetchedAt) : null;
      if (d.page !== L.page) { L.page = d.page; R.key = JSON.stringify({ ...body, page: d.page }); }
    } catch (e) {
      if (key !== R.key) return;
      if (e.status === 404 || e.status === 405) R.on = false; else R.status = "error";
    }
    h.render();
  }

  async function loadPlaces() {
    R.places = [];
    try {
      const d = await getJson("/api/jobs/places");
      R.places = d.places.map((p) => ({ countries: [p.country], places: [p] }));
    } catch (e) {
      if (e.status === 404 || e.status === 405) R.on = false; else R.places = null;
      if (!R.places && R.on) return;
    }
    h.render();
  }
  // What the place filters choose from: the server's distinct places, or the loaded list.
  const placed = () => {
    if (L.status === "ready" || !serverSide()) { ensure(); return L.jobs; }
    if (!R.places) setTimeout(() => { if (!R.places) loadPlaces(); }, 0);
    return R.places || [];
  };
  const initials = (s) => s.slice(0, 2).toUpperCase();
  const ago = (d) => { const a = age(d); return a ? `Posted ${a === "Today" ? "today" : a}` : "Date not stated"; };
  const summary = (f) => [`<span class="ok">✓ ${f.fit} of ${f.rules.length} rules fit</span>`, f.miss ? `<span class="bad">✕ ${f.miss} ${f.miss === 1 ? "doesn’t" : "don’t"}</span>` : "", f.unknown ? `<span class="muted">${f.unknown} not stated</span>` : ""].filter(Boolean).join(" · ");

  function filtered(S = h.S()) {
    let list = S.liveTab === "saved" ? Object.values(S.liveSaved) : L.jobs.filter((j) => matchesTitle(j.title, S.titles));
    list = list.filter((j) => placeOk(j, S) && S.jobState[j.id] !== "hidden" && (S.liveTab === "saved" || passesDealBreakers(j, S.moreRules)));
    const q = S.query.trim().toLowerCase();
    if (q) list = list.filter((j) => `${j.title} ${j.company} ${j.location}`.toLowerCase().includes(q));
    const rows = list.map((j) => ({ j, f: fitFor(j, S, h.visaOn()) }));
    const newest = (a, b) => new Date(b.j.posted) - new Date(a.j.posted);
    return rows.sort(S.liveSort === "Most rules fit" ? (a, b) => b.f.fit - a.f.fit || a.f.miss - b.f.miss || newest(a, b) : newest);
  }

  const card = ({ j, f }) => `<article class="panel jobcard" data-a="liveopen" data-v="${esc(j.id)}">
    <div class="row" style="align-items:flex-start;gap:16px"><button class="opener grow" data-a="liveopen" data-v="${esc(j.id)}">${mono(initials(j.company), j.company, j.logoDomain)}<span class="grow"><span class="t-heading-16" style="display:block">${esc(j.title)}</span><span class="t-body-14 muted" style="display:block;margin-top:4px">${esc(j.company)}</span></span></button>
      <div class="row">${btn(h.S().liveSaved[j.id] ? "Saved ✓" : "Save", { a: "livesave", v: j.id })}${btn("Not interested", { a: "livehide", v: j.id, cls: "ghost u" })}</div></div>
    <p class="meta t-body-14">${esc([j.location || "Location not stated", pay(j), ago(j.posted)].join(" · "))}</p>
    <div class="foot"><span class="t-body-14-m">${summary(f)}</span></div></article>`;

  // Previous, page numbers (with gaps for long lists) and Next.
  function pager(total, pages) {
    if (pages < 2) return "";
    const nums = [...new Set([1, L.page - 1, L.page, L.page + 1, pages])].filter((n) => n >= 1 && n <= pages).sort((a, b) => a - b);
    const items = nums.map((n, i) => `${i && n - nums[i - 1] > 1 ? '<span class="pager-gap" aria-hidden="true">…</span>' : ""}<button class="pager-btn" data-a="livepage" data-v="${n}" aria-label="Page ${n}" ${n === L.page ? 'aria-current="page"' : ""}>${n}</button>`).join("");
    const step = (label, to, off) => `<button class="pager-btn" data-a="livepage" data-v="${to}" ${off ? "disabled" : ""}>${label}</button>`;
    return `<nav class="pager" aria-label="Job list pages">${step("← Previous", L.page - 1, L.page === 1)}${items}${step("Next →", L.page + 1, L.page === pages)}
      <span class="pager-count t-body-14 muted">${(L.page - 1) * PER_PAGE + 1}–${Math.min(L.page * PER_PAGE, total)} of ${total}</span></nav>`;
  }

  // "Widen filters": what empties the list is what the list filters on (here, in `filtered`, and on the server, JobSearch):
  // job titles, the place, the search box and the deal-breakers. The other fit rules only sort, so they are not offered. Each button may show how
  // many postings it would bring back: worked out here from the loaded list, or with one search of one posting per
  // button, sent only while the list is empty, after a pause.
  const RELAX = [
    ["titles", "Show all job titles", (S) => Object.values(S.titles).some(Boolean), (S) => ({ titles: Object.fromEntries(Object.keys(S.titles).map((t) => [t, false])) }), "Showing all job titles."],
    ["place", "Any location", (S) => !!(S.country || S.region || S.city), () => ({ country: "", region: "", city: "" }), "Showing every location."],
    ["query", "Clear the search", (S) => !!S.query.trim(), () => ({ query: "" }), "Search cleared."],
    ["deal", "Turn off deal-breakers", (S) => dealBreakersOn(S.moreRules) > 0, (S) => ({ moreRules: Object.fromEntries(Object.keys(S.moreRules).map((k) => [k, false])) }), "Deal-breakers turned off."],
  ];
  const W = { counts: {}, timer: 0 };
  const relaxed = (S, change) => ({ ...S, ...change(S) });
  function widenCounts(S, paged) {
    const active = RELAX.filter(([, , on]) => on(S)).slice(0, 5);
    if (!paged) return Object.fromEntries(active.map(([k, , , change]) => [k, filtered(relaxed(S, change)).length]));
    const asks = active.map(([k, , , change]) => [k, JSON.stringify({ ...searchBody(relaxed(S, change)), page: 1, pageSize: 1 })]);
    const todo = asks.filter(([, key]) => !(key in W.counts));
    if (todo.length) {
      clearTimeout(W.timer);
      W.timer = setTimeout(async () => {
        await Promise.all(todo.map(async ([, key]) => {
          if (key in W.counts) return;
          W.counts[key] = null;
          try { W.counts[key] = (await api.send("POST", "/api/jobs/search", JSON.parse(key))).total; } catch { /* shown without a count */ }
        }));
        h.render();
      }, 400);
    }
    return Object.fromEntries(asks.map(([k, key]) => [k, Number.isInteger(W.counts[key]) ? W.counts[key] : null]));
  }
  function widenPanel(S, paged) {
    const counts = widenCounts(S, paged), active = RELAX.filter(([, , on]) => on(S));
    const buttons = active.map(([k, label]) => btn(counts[k] == null ? label : `${label} · ${counts[k]} posting${counts[k] === 1 ? "" : "s"}`, { a: "widen", v: k, cls: "sm" })).join("");
    return `<div class="panel widen"><h3 class="t-heading-16">No jobs match all your rules</h3><p class="t-body-14 muted" style="margin-top:8px">${active.length ? `Widen one filter to see more postings. ${dealBreakersOn(S.moreRules) ? `${dealBreakerLine(dealBreakersOn(S.moreRules))}: they hide postings entirely. The other fit rules only sort the list.` : "Your fit rules only sort the list, so they are not the cause."}` : "No open postings right now. Try again later."}</p>${buttons ? `<div class="row wrap-row" style="margin-top:16px;gap:8px">${buttons}</div>` : ""}</div>`;
  }

  function jobsView() {
    const S = h.S(), paged = serverSide() && S.liveTab !== "saved";
    if (!serverSide()) ensure();
    const filters = JSON.stringify([S.query, S.liveTab, S.liveSort, S.titles, S.level, S.exp, S.loc, S.salary, S.skills, S.auth, S.country, S.region, S.city, S.moreRules]);
    if (filters !== L.filters) { L.filters = filters; L.page = 1; }
    if (paged) wantPage(S);
    const rows = paged ? R.jobs.map((j) => ({ j, f: fitFor(j, S, h.visaOn()) })) : L.status === "ready" || S.liveTab === "saved" ? filtered() : [];
    const total = paged ? R.total : rows.length;
    const status = paged ? (R.status === "loading" && R.jobs.length ? "ready" : R.status) : L.status;
    const state = status === "idle" || status === "loading" ? `<div class="panel" role="status">${"Loading real postings from company job boards…"}</div>`
      : status === "error" ? `<div class="panel"><h3 class="t-heading-16">Couldn’t load live jobs</h3><p class="t-body-14 muted" style="margin-top:8px">Check your internet connection, then try again.</p><div style="margin-top:16px">${btn("Try again", { a: "livereload", cls: "primary" })}</div></div>` : "";
    const pages = Math.max(1, Math.ceil(total / PER_PAGE));
    if (total && !paged) L.page = Math.min(L.page, pages); // e.g. after hiding the last job on the last page
    const list = S.liveTab === "saved" || status === "ready"
      ? (paged ? rows : rows.slice((L.page - 1) * PER_PAGE, L.page * PER_PAGE)).map(card).join("") || (S.liveTab === "saved" ? `<div class="panel"><h3 class="t-heading-16">Nothing saved yet</h3><p class="t-body-14 muted" style="margin-top:8px">Live jobs you save show up here.</p></div>` : widenPanel(S, paged))
      : state;
    return `<div class="wrap"><h1 class="t-heading-28">Jobs</h1>
      <p class="t-body-15 muted" style="margin-top:8px">${`Real postings from ${boards() ? boards() + " " : ""}company job boards.`}${L.at ? ` Fetched at ${L.at.toLocaleTimeString([], { hour: "numeric", minute: "2-digit" })}.` : ""} <button class="link" data-a="livereload">Refresh</button></p>
      ${L.failed.length ? `<div class="banner warn"><span class="t-body-14">Couldn’t load: ${esc(L.failed.join(", "))}.</span></div>` : ""}
      <div class="row" style="padding-top:24px;gap:16px"><div class="grow"><input class="input" data-a="query" data-input placeholder="Search by role, company or location" value="${esc(S.query)}" aria-label="Search live jobs"></div><div class="sort-w">${select(["Newest", "Most rules fit"], S.liveSort, "livesort", "Sort")}</div>${h.saveSearch?.() ?? ""}</div>
      <div class="jobs-grid" style="margin-top:24px">
        <button class="btn rules-toggle" data-a="rulestoggle" aria-expanded="${!!h.ui().rulesOpen}">${h.ui().rulesOpen ? "Hide fit rules" : "Edit fit rules"}</button>
        <aside class="panel rules-panel ${h.ui().rulesOpen ? "open" : ""}"><h2 class="t-heading-16" style="margin-bottom:24px">Your fit rules</h2>${h.fitFields()}</aside>
        <section><div class="segmented">${[["all", "All"], ["saved", `Saved · ${Object.keys(S.liveSaved).length}`]].map(([k, l]) => `<button class="tab ${S.liveTab === k ? "active" : ""}" data-a="livetab" data-v="${k}">${l}</button>`).join("")}</div>
          <p class="t-body-14 muted" style="padding-top:12px">${status === "ready" || S.liveTab === "saved" ? `${total} posting${total === 1 ? "" : "s"}${S.liveTab !== "saved" && dealBreakersOn(S.moreRules) ? ` · ${dealBreakerLine(dealBreakersOn(S.moreRules))}` : ""}. Anything a posting doesn’t say shows as “not stated”.` : ""}</p>
          <div class="stack" style="margin-top:16px">${list}</div>
          ${pager(total, pages)}</section>
      </div></div>`;
  }

  function detailView(id) {
    const S = h.S(), j = find(id);
    if (!j) { ensure(); return `<div class="wrap"><a class="back t-body-14" href="#/jobs">← Back</a><div class="panel" style="margin-top:16px">${L.status === "ready" ? "This posting is no longer on the company’s board." : L.status === "error" ? "Couldn’t load live jobs. Go back and try again." : "Loading the posting…"}</div></div>`; }
    const f = fitFor(j, S, h.visaOn(), textFor(j)), named = skillsOf(j);
    const mine = new Set([...S.onb.skills, ...(S.onb.skills.includes("Component library") ? ["Design systems"] : []), ...(S.onb.skills.includes("Accessibility") ? ["Accessibility (WCAG)"] : [])]);
    const has = named.filter((n) => mine.has(n)), not = named.filter((n) => !mine.has(n));
    const asking = S.opened.some((o) => o.id === j.id), isApplied = S.apps.some((a) => a.id === j.id + "-app");
    const li = (q) => `https://www.linkedin.com/search/results/people/?keywords=${encodeURIComponent(q)}`;
    const tiles = (arr, mark) => (arr.length ? `<div class="items">${arr.map((n) => `<span class="tile">${mark} ${esc(n)}</span>`).join("")}</div>` : `<p class="t-body-14 muted">None found.</p>`);
    return `<div class="wrap"><div class="row between"><a class="back t-body-14" href="#/jobs">← Back</a><span class="eyebrow">Live posting · ${esc(ago(j.posted))}</span></div>
      <div class="two job-two" style="margin-top:8px">
        <article class="panel posting">
          <div class="row wrap-row" style="gap:16px">${mono(initials(j.company), j.company, j.logoDomain)}<h1 class="t-heading-20 grow">${esc(j.title)}</h1>${btn(S.liveSaved[j.id] ? "Saved ✓" : "Save", { a: "livesave", v: j.id })}${btn("Apply on company site ↗", { a: "liveapply", v: j.id })}</div>
          <p class="t-body-14 muted" style="margin-top:16px">${esc([j.company, j.location || "Location not stated", j.workplace, pay(j)].filter(Boolean).join(" · "))}</p>
          <p class="t-body-14 muted" style="margin-top:4px">Confirm this posting on the company’s own site before you apply.</p>
          ${isApplied ? `<div class="banner"><span class="t-body-14-m">Marked as applied. It’s in Applied.</span></div>` : asking ? `<div class="banner"><div class="grow"><div class="t-body-14-m">Did you apply to ${esc(j.company)}?</div><div class="t-body-14 muted">You opened the company site.</div></div>${btn("Yes, mark applied", { a: "markapplied", v: j.id, cls: "primary" })}${btn("Not yet", { a: "dismiss", v: j.id })}</div>` : ""}
          ${knowBlock(j)}
          <div class="strip"><div class="eyebrow">Search LinkedIn in your own account</div><div class="row wrap-row" style="margin-top:8px"><a class="btn" style="text-decoration:none" target="_blank" rel="noopener noreferrer" href="${li(j.company + (isDesign(j.title) ? " design" : " " + j.title.split(/[,(\-–]/)[0].trim()))}">${isDesign(j.title) ? "Design team" : "People in similar roles"} ↗</a><a class="btn" style="text-decoration:none" target="_blank" rel="noopener noreferrer" href="${li(j.company + " recruiter")}">Recruiters ↗</a></div></div>
          ${teamBlock(j)}
          <div class="divider" style="margin:16px -24px 0"></div>
          ${postingText(j)}</article>
        <aside class="panel side-fit">
          <div class="side-scroll skill-groups" tabindex="0" role="region" aria-label="Does this job fit you?"><h2 class="t-heading-20">Does this job fit you?</h2><p class="t-body-14-m" style="margin-top:8px">${summary(f)}</p>
            <div style="margin-top:16px">${f.rules.map((r) => `<div class="rule-row"><span class="${r.state === "fit" ? "ok" : r.state === "miss" ? "bad" : "muted"}" aria-label="${r.state === "fit" ? "Fits" : r.state === "miss" ? "Does not fit" : "Not stated"}">${r.state === "fit" ? "✓" : r.state === "miss" ? "✕" : "?"}</span><div><div class="t-body-14-m">${r.name}</div><div class="t-body-14 muted">${esc(r.detail)}</div></div></div>`).join("")}</div>
            <h2 class="t-heading-20" style="margin-top:24px">Skills the posting names</h2><p class="t-body-14 muted" style="margin-top:4px">Found by keyword, so some wording may be missed. Check the posting.</p>
            <div class="grp"><span class="eyebrow">In your profile skills</span>${tiles(has, "✓")}</div>
            <div class="grp"><span class="eyebrow">Not in your profile skills</span>${tiles(not, "⊘")}</div></div>
          <div class="side-foot">${h.resumeBar(j)}</div>
        </aside></div></div>`;
  }

  const actions = {
    livehunter: (el) => findTeam(el.dataset.v),
    livecopy: (el) => { navigator.clipboard?.writeText(el.dataset.v); h.toast("Email copied."); },
    livereload: () => { R.key = null; R.places = null; if (serverSide() && h.S().liveTab !== "saved") { R.status = "idle"; h.render(); } else { L.status = "idle"; load(); } },
    // Clears everything that narrows the list. Jobs marked "Not interested" stay hidden.
    widen: (el) => {
      const S = h.S(), r = RELAX.find(([k]) => k === el.dataset.v); if (!r) return;
      const change = r[3](S), before = Object.fromEntries(Object.keys(change).map((k) => [k, S[k]]));
      Object.assign(S, change); L.page = 1;
      h.setUndo(() => { Object.assign(S, before); L.page = 1; });
      h.toast(r[4], true);
    },
    liveall: () => { const S = h.S(); Object.keys(S.titles).forEach((t) => { S.titles[t] = false; }); S.query = S.country = S.region = S.city = ""; S.liveTab = "all"; L.page = 1; h.go("jobs"); h.render(); },
    livetab: (el) => { h.S().liveTab = el.dataset.v; h.render(); },
    livepage: (el) => { L.page = Number(el.dataset.v); h.render(); const top = document.querySelector(".jobs-grid"); top?.scrollIntoView({ block: "start" }); document.querySelector('.pager [aria-current="page"]')?.focus({ preventScroll: true }); },
    livesort: (el) => { h.S().liveSort = el.value; h.render(); },
    liveopen: (el) => h.go("live/" + el.dataset.v),
    livesave: (el) => { const S = h.S(), id = el.dataset.v, j = find(id); if (S.liveSaved[id]) delete S.liveSaved[id]; else if (j) S.liveSaved[id] = j; h.render(); },
    livehide: (el) => { const S = h.S(), id = el.dataset.v; S.jobState[id] = "hidden"; h.setUndo(() => { delete S.jobState[id]; }); h.toast("Job hidden.", true); },
    // The scheme is checked here and not only server-side: ingest.Normalizer.safeUrl already keeps
    // `url` to https or "", but the demo seed writes rows straight to the table and the column has no
    // constraint, so a `javascript:` value must never reach window.open. Same guard as the "Open the
    // original posting" link above.
    liveapply: (el) => { const S = h.S(), j = find(el.dataset.v); if (!/^https?:\/\//i.test(j?.url || "")) return h.toast("This posting has no safe link."); window.open(j.url, "_blank", "noopener,noreferrer"); if (!S.opened.some((o) => o.id === j.id)) S.opened.push({ id: j.id, company: j.company, title: j.title }); h.render(); },
  };

  // Today's list: your titles, most rules fit first.
  function top(n) {
    ensure();
    const S = h.S();
    const rows = L.jobs.filter((j) => matchesTitle(j.title, S.titles) && placeOk(j, S) && S.jobState[j.id] !== "hidden" && passesDealBreakers(j, S.moreRules)).map((j) => ({ j, f: fitFor(j, S, h.visaOn()) }))
      .sort((a, b) => b.f.fit - a.f.fit || a.f.miss - b.f.miss || new Date(b.j.posted) - new Date(a.j.posted)).slice(0, n)
      .map(({ j, f }) => ({ j, summary: summary(f) }));
    return { rows, status: L.status, at: L.at?.toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }) };
  }

  // Newest postings for your titles.
  function newest(n) {
    const S = h.S();
    return L.jobs.filter((j) => matchesTitle(j.title, S.titles) && placeOk(j, S) && S.jobState[j.id] !== "hidden" && passesDealBreakers(j, S.moreRules))
      .sort((a, b) => new Date(b.posted) - new Date(a.posted)).slice(0, n);
  }
  // Posted within the last `hours`, newest first, from the loaded list (today-ladder.js has the rules).
  const recent = (hours, opts) => recentIn(L.jobs, h.S(), hours, opts);

  // Today asks the server for only what it shows (POST /api/jobs/today): its top matches and its "Popping up now"
  // row. An API without that endpoint (404 or 405, or an answer in another shape) leaves `on` false, and Today
  // works from the whole list, as it used to.
  const T = { on: true, key: null, status: "idle", top: [], popping: null };
  function wantToday(S) {
    const { titles, country, region, city, hidden, rules } = searchBody(S), body = { titles, country, region, city, hidden, rules }, key = JSON.stringify(body);
    if (key === T.key) return;
    T.key = key; T.status = "loading";
    setTimeout(() => fetchToday(body, key), 0);
  }
  async function fetchToday(body, key) {
    try {
      const d = await api.send("POST", "/api/jobs/today", body);
      if (key !== T.key) return;
      if (!Array.isArray(d?.top) || !Array.isArray(d?.popping?.items) || typeof d.popping.step !== "string") T.on = false;
      else {
        T.top = d.top; T.popping = d.popping; T.status = "ready";
        for (const j of [...d.top, ...d.popping.items]) R.seen[j.id] = j;
        L.at = d.fetchedAt ? new Date(d.fetchedAt) : null;
      }
    } catch (e) {
      if (key !== T.key) return;
      if (e.status === 404 || e.status === 405) T.on = false; else T.status = "error";
    }
    h.render();
  }
  // What was asked for stays on screen while a newer answer is on its way; a job hidden meanwhile goes at once.
  const todayStatus = () => (T.status === "loading" && T.popping ? "ready" : T.status);
  const shown = (list) => list.filter((j) => h.S().jobState[j.id] !== "hidden");
  // Today's top matches: from the server when it can, else top() over the whole list.
  function todayTop(n) {
    if (!T.on) return top(n);
    const S = h.S();
    wantToday(S);
    if (!T.on) return top(n);
    const rows = shown(T.top).slice(0, n).map((j) => ({ j, summary: summary(fitFor(j, S, h.visaOn())) }));
    return { rows, status: todayStatus(), at: L.at?.toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }) };
  }
  // The "Popping up now" row as the server picked it, { step, items, ready }, or null when Today uses the whole list.
  function todayPopping() {
    if (!T.on) return null;
    wantToday(h.S());
    return { step: T.popping?.step ?? "7d", items: shown(T.popping?.items ?? []), ready: todayStatus() === "ready" };
  }
  const loadState = () => L.status;
  // Countries among the loaded jobs, for the Country filter in the fit settings.
  const countries = () => countryOptions(placed());

  // States of a country, and cities of a state (of the country when no state), for the State and City filters.
  const regions = (country) => regionOptions(placed(), country);
  const cities = (country, region) => cityOptions(placed(), country, region);

  return { jobsView, detailView, actions, find, textFor, top, newest, recent, loadState, countries, regions, cities, todayTop, todayPopping };
}
