// Live jobs: real postings from public company job boards (no key, read-only).
// Nothing about the user is sent. Postings are treated as untrusted text and always escaped.
// Contacts appear only when you ask, from Hunter (verified only). SeekFolio never submits applications.

import { age } from "./bubbles.js";

export const BOARDS = [
  ["greenhouse", "figma", "Figma"], ["greenhouse", "airbnb", "Airbnb"], ["greenhouse", "duolingo", "Duolingo"],
  ["greenhouse", "asana", "Asana"], ["greenhouse", "pinterest", "Pinterest"], ["greenhouse", "reddit", "Reddit"],
  ["ashby", "linear", "Linear"], ["ashby", "ramp", "Ramp"], ["ashby", "notion", "Notion"], ["lever", "spotify", "Spotify"],
  ["workday", "salesforce", "Salesforce"], ["workday", "expedia", "Expedia"],
  ["greenhouse", "stripe", "Stripe"], ["greenhouse", "databricks", "Databricks"], ["greenhouse", "cloudflare", "Cloudflare"], ["greenhouse", "discord", "Discord"], ["greenhouse", "instacart", "Instacart"], ["greenhouse", "lyft", "Lyft"], ["greenhouse", "dropbox", "Dropbox"], ["greenhouse", "gitlab", "GitLab"], ["greenhouse", "coinbase", "Coinbase"], ["greenhouse", "anthropic", "Anthropic"], ["greenhouse", "datadog", "Datadog"], ["greenhouse", "mongodb", "MongoDB"],
].filter((b) => b[0] !== "workday"); // public demo: Workday boards need a server, so they are left out

export const DOMAINS = { Figma: "figma.com", Airbnb: "airbnb.com", Duolingo: "duolingo.com", Asana: "asana.com", Pinterest: "pinterest.com", Reddit: "reddit.com", Linear: "linear.app", Ramp: "ramp.com", Notion: "notion.so", Spotify: "spotify.com", Salesforce: "salesforce.com", Stripe: "stripe.com", Databricks: "databricks.com", Cloudflare: "cloudflare.com", Discord: "discord.com", Instacart: "instacart.com", Lyft: "lyft.com", Dropbox: "dropbox.com", GitLab: "gitlab.com", Coinbase: "coinbase.com", Anthropic: "anthropic.com", Datadog: "datadoghq.com", MongoDB: "mongodb.com", Expedia: "expediagroup.com" };

const SKILL_PATTERNS = [
  ["Figma", /\bfigma\b/i], ["Interaction design", /interaction design/i], ["Prototyping", /prototyp/i], ["Design systems", /design systems?\b/i],
  ["Accessibility (WCAG)", /accessibility|\bwcag\b/i], ["Usability testing", /usability (test|stud|research)/i], ["User research", /(user|customer) research/i],
  ["Wireframing", /wirefram/i], ["Visual design", /visual design/i], ["Cross-functional collaboration", /cross[- ]functional/i],
  ["A/B testing", /a\/b test|experimentation/i], ["SQL", /\bsql\b/i], ["B2B SaaS", /\bb2b\b|\bsaas\b/i],
];
const isDesign = (t) => /design/i.test(t) && !/engineer|instructional|learning design|recruiter|program manager|chip|silicon|asic|physical|mechanical|electrical/i.test(t);

// Engineering and manager roles are loaded from the Workday sites only.
const KIND = {
  design: isDesign,
  "Software Engineer": (t) => /software.*\b(engineer|developer)\b/i.test(t),
  Manager: (t) => /\bmanager\b/i.test(t),
};
const loadable = (t) => Object.values(KIND).some((is) => is(t));

// Job titles from the fit rules decide what shows. None selected shows every job.
export function matchesTitle(title, titles) {
  const on = Object.keys(titles).filter((t) => titles[t]);
  return !on.length || on.some((t) => (t !== "design" && KIND[t] ? KIND[t](title) : title.toLowerCase().includes(t.toLowerCase())));
}

// Postings from the last 24 hours are loaded whatever the role (Workday gives no time, so not those).
const fresh = (posted) => { const age = Date.now() - new Date(posted).getTime(); return age >= 0 && age <= 864e5; };

// HTML -> plain text lines. DOMParser documents never run scripts or load resources.
const parse = (html) => new DOMParser().parseFromString(html || "", "text/html");
const toText = (html) => parse(String(html || "").replace(/<(\/p|\/li|br\s*\/?|\/h\d|\/div|\/ul|\/ol)>/gi, "$&\n").replace(/<li[^>]*>/gi, "$&• ")).body.textContent
  .replace(/ /g, " ").replace(/[ \t]+/g, " ").replace(/•\s*\n/g, "• ").replace(/\n\s*\n\s*\n+/g, "\n\n").trim();
const safeUrl = (u) => (/^https:\/\//i.test(u || "") ? u : "");
const money = (n) => "$" + Math.round(n / 1000) + "k";

// Salary only when the posting states a yearly USD range.
function salaryFromText(text) {
  const m = text.match(/\$\s?(\d{2,3}),?(\d{3})\s*(?:USD)?\s*(?:-|–|—|to)\s*\$?\s?(\d{2,3}),?(\d{3})/);
  if (!m) return null;
  const min = +(m[1] + m[2]), max = +(m[3] + m[4]);
  return min >= 30000 && max >= min ? { min, max } : null;
}

const base = (o) => ({ ...o, url: safeUrl(o.url), salary: o.salary || salaryFromText(o.text) });

async function getJson(url) {
  const ctl = new AbortController(), t = setTimeout(() => ctl.abort(), 20000);
  try { const r = await fetch(url, { signal: ctl.signal, credentials: "omit", referrerPolicy: "no-referrer" }); if (!r.ok) throw new Error(r.status); return await r.json(); }
  finally { clearTimeout(t); }
}

export const SOURCES = {
  // Workday sites don't allow direct browser requests, so these come through server.py.
  async workday(token, company) {
    const r = { ok: false }; // public demo: no server, Workday boards are skipped
    if (!r.ok) throw new Error(r.status);
    return (await r.json()).jobs.filter((j) => loadable(j.title || "")).map((j) => {
      const abroad = j.country && !/united states/i.test(j.country) ? j.country : "";
      return base({ id: `wd-${token}-${String(j.jobReqId).replace(/[^\w-]/g, "")}`, company, title: j.title,
        location: [j.location, ...(j.additionalLocations || []), abroad].filter(Boolean).join("; "), workplace: "", foreign: !!abroad, posted: j.startDate, url: j.externalUrl, text: toText(j.jobDescription) });
    });
  },
  async greenhouse(token, company) {
    const root = `https://boards-api.greenhouse.io/v1/boards/${token}/jobs`;
    const all = (await getJson(root)).jobs;
    const list = [...all.filter((j) => isDesign(j.title)), ...all.filter((j) => !isDesign(j.title) && fresh(j.first_published)).slice(0, 15)];
    const full = await Promise.allSettled(list.map((j) => getJson(`${root}/${j.id}?pay_transparency=true`)));
    return full.filter((r) => r.status === "fulfilled").map(({ value: j }) => {
      const pay = (j.pay_input_ranges || []).find((p) => p.currency_type === "USD" && p.min_cents >= 3000000);
      return base({ id: `gh-${token}-${j.id}`, company, title: j.title, location: j.location?.name || "", workplace: "", posted: j.first_published || j.updated_at, url: j.absolute_url,
        text: toText(parse(j.content).body.textContent), salary: pay ? { min: pay.min_cents / 100, max: pay.max_cents / 100 } : null });
    });
  },
  async ashby(token, company) {
    const d = await getJson(`https://api.ashbyhq.com/posting-api/job-board/${token}`);
    return d.jobs.filter((j) => (isDesign(j.title) || fresh(j.publishedAt)) && j.isListed !== false).map((j) => base({ id: `as-${token}-${j.id}`, company, title: j.title,
      location: [j.location, ...(j.secondaryLocations || []).map((s) => s.location)].filter(Boolean).join("; "),
      workplace: j.workplaceType || (j.isRemote ? "Remote" : ""), posted: j.publishedAt, url: j.jobUrl, text: j.descriptionPlain || toText(j.descriptionHtml) }));
  },
  async lever(token, company) {
    const d = await getJson(`https://api.lever.co/v0/postings/${token}?mode=json`);
    return d.filter((j) => isDesign(j.text) || fresh(j.createdAt)).map((j) => {
      const r = j.salaryRange;
      return base({ id: `lv-${token}-${j.id}`, company, title: j.text, location: j.categories?.location || "", workplace: j.workplaceType === "unspecified" ? "" : j.workplaceType || "",
        posted: j.createdAt, url: j.hostedUrl,
        text: [j.descriptionPlain, ...(j.lists || []).map((l) => `${l.text}\n${toText(l.content)}`), j.additionalPlain].filter(Boolean).join("\n\n"),
        salary: r && r.currency === "USD" && r.min >= 30000 ? { min: r.min, max: r.max } : null });
    });
  },
};

// The sample profile is based in Seattle, so a role listed only outside the US does not fit.
const ABROAD = /london|vancouver|toronto|montreal|canada|tel aviv|israel|stockholm|sweden|dublin|ireland|paris|france|berlin|germany|amsterdam|tokyo|japan|singapore|sydney|australia|india|bangalore|bengaluru|mexico|brazil|s[aã]o paulo|united kingdom|\bUK\b|europe|emea|apac/i;
const US = /united states|california|illinois|washington|texas|colorado|georgia|massachusetts|\bUSA?\b|, ?(AL|AZ|CA|CO|CT|DC|FL|GA|IL|MA|MD|MI|MN|NC|NJ|NY|OH|OR|PA|TN|TX|UT|VA|WA)\b|new york|san francisco|seattle|los angeles|chicago|boston|austin/i;

/* ---------- Fit rules: "fit", "miss" or "unknown" (not stated). Never guessed. ---------- */
export function fitFor(job, S, sponsorNeeded) {
  const rules = [], add = (name, state, detail) => rules.push({ name, state, detail });
  const t = job.title.toLowerCase();
  const level = /\b(staff|principal)\b/.test(t) ? "Staff" : /\b(senior|sr\.?|lead)\b/.test(t) ? "Senior" : /\b(junior|jr\.?|intern|associate|new grad|early career)\b/.test(t) ? "Entry" : null;
  add("Level", !level ? "unknown" : level === S.level ? "fit" : "miss", level ? `Title says ${level}` : "Level not stated in the title");

  const exp = job.text.match(/(\d{1,2})\s*(?:\+|(?:-|–|to)\s*\d{1,2}\+?)?\s*years?(?:['’])?\s*(?:of)?\s*[^.\n]{0,40}?(?:experience|design)/i);
  const mine = parseInt(S.exp, 10);
  add("Experience", !exp ? "unknown" : +exp[1] <= mine ? "fit" : "miss", exp ? `Asks for ${exp[1]}+ years` : "Years not stated");

  const where = `${job.location} ${job.workplace}`.toLowerCase();
  const remote = /remote/.test(where), hybrid = /hybrid/.test(where), onsite = /on-?site/.test(where), seattle = /seattle/.test(where);
  let loc = "unknown";
  if (S.loc === "Remote only") loc = remote ? "fit" : hybrid || onsite ? "miss" : "unknown";
  else if (S.loc === "Remote or hybrid") loc = remote || hybrid ? "fit" : onsite ? "miss" : "unknown";
  else if (S.loc === "Seattle / Hybrid") loc = seattle ? "fit" : job.location ? "miss" : "unknown";
  else loc = onsite ? "fit" : remote ? "miss" : "unknown";
  const abroad = (job.foreign || ABROAD.test(job.location)) && !US.test(job.location);
  add("Location", abroad ? "miss" : loc, ([job.location, job.workplace].filter(Boolean).join(" · ") || "Location not stated") + (abroad ? " · outside the US" : ""));

  const floor = parseInt(S.salary.replace(/\D/g, ""), 10);
  add("Salary floor", !job.salary ? "unknown" : job.salary.max >= floor ? "fit" : "miss", job.salary ? `${money(job.salary.min)}–${money(job.salary.max)}` : "Salary not stated");

  const must = Object.keys(S.skills).filter((k) => S.skills[k]);
  const absent = must.filter((k) => !SKILL_PATTERNS.find(([n]) => n === k)?.[1].test(job.text));
  add("Must-have skills", absent.length ? "miss" : "fit", absent.length ? `${absent.join(", ")} not mentioned` : must.length ? `Mentions ${must.join(", ")}` : "None selected");

  if (sponsorNeeded) {
    const no = /(unable|not able|not eligible|do(es)? not|don['’]t|cannot|can['’]t|will not|won['’]t|no)\b[^.\n]{0,60}sponsor|without[^.\n]{0,40}sponsorship/i.test(job.text);
    const yes = !no && /sponsorship (is )?(available|offered)|we (do |will |can )?sponsor\b|visa sponsorship:?\s*yes/i.test(job.text);
    add("Work authorization", no ? "miss" : yes ? "fit" : "unknown", no ? "Posting says no sponsorship" : yes ? "Posting offers sponsorship" : "Sponsorship not stated");
  }
  return { rules, fit: rules.filter((r) => r.state === "fit").length, miss: rules.filter((r) => r.state === "miss").length, unknown: rules.filter((r) => r.state === "unknown").length };
}

export const skillsIn = (text) => SKILL_PATTERNS.filter(([, re]) => re.test(text)).map(([n]) => n);

/* ---------- Screens and actions ---------- */
export function createLive(h) {
  const { esc, btn, mono, select } = h;
  // Hunter results stay in memory only: real people's emails are never saved in the browser.
  const TEAMS = {};
  const PROBLEMS = { no_key: "Add your Hunter API key to use this. See README, “Hunter”.", bad_key: "Hunter rejected the API key. Check it in your .env file.", quota: "Your Hunter searches for this period are used up.", rate_limit: "Hunter says too many requests. Wait a moment and try again.", no_server: "Email lookups are switched off in this public demo. The walkthrough video shows how they work." };

  async function findTeam(domain) {
    TEAMS[domain] = { status: "loading" }; h.render();
    try {
      const r = { ok: false, json: async () => ({ error: "no_server" }) }; // public demo: email lookups are off
      const d = await r.json().catch(() => ({ error: "no_server" }));
      TEAMS[domain] = r.ok ? { status: "ready", ...d } : { status: "error", error: d.error };
    } catch { TEAMS[domain] = { status: "error", error: "no_server" }; }
    h.render();
  }

  function teamBlock(j) {
    const domain = DOMAINS[j.company]; if (!domain) return "";
    const t = TEAMS[domain];
    let body;
    if (!t) body = `<p class="t-body-14 muted" style="margin-top:8px">Looks up verified design and recruiting emails at ${domain}. Uses one Hunter search if it finds anyone.</p><div style="margin-top:12px">${btn("Find verified emails", { a: "livehunter", v: domain })}</div>`;
    else if (t.status === "loading") body = `<p class="t-body-14 muted" style="margin-top:8px" role="status">Checking Hunter…</p>`;
    else if (t.status === "error") body = `<p class="t-body-14" style="margin-top:8px">${PROBLEMS[t.error] || "Couldn’t reach Hunter. Try again."}</p><div style="margin-top:12px">${btn("Try again", { a: "livehunter", v: domain })}</div>`;
    else if (!t.people.length) body = `<p class="t-body-14 muted" style="margin-top:8px">Hunter has no verified design or recruiting emails for ${domain}. Nothing is guessed.</p>`;
    else body = `${t.test ? `<div class="banner warn" style="margin-top:8px"><span class="t-body-14">Hunter test key: these are dummy results.</span></div>` : ""}${t.people.map((p) => `<div class="person">${`${h.ava({ ini: (p.name || p.email).slice(0, 2).toUpperCase() })}`}<div class="grow"><div class="t-heading-16">${esc(p.name || "Name not listed")}</div><div class="t-body-14 muted">${esc(p.position || "Title not listed")}</div><div class="t-body-14" style="overflow-wrap:anywhere">${esc(p.email)}</div><div class="eyebrow verified" style="margin-top:4px">✓ Verified · Hunter ${Number(p.confidence) || 0}%${p.checked ? ` · checked ${esc(p.checked)}` : ""}</div>${p.sources.map((u, i) => `<a class="link t-body-14" style="margin-right:12px" target="_blank" rel="noopener noreferrer" href="${esc(u)}">Source ${i + 1} ↗</a>`).join("")}</div>${btn("Copy email", { a: "livecopy", v: p.email })}</div>`).join("")}<p class="t-body-14 muted" style="margin-top:8px">From Hunter, company-wide: they may not be hiring for this role. Nothing is sent from here.</p>`;
    return `<div class="strip"><div class="eyebrow">Hiring contacts · Hunter</div>${body}</div>`;
  }
  function knowBlock(j) {
    const w = h.way(j), all = [...w.know, ...w.team]; if (!all.length) return "";
    const line = [w.know.length ? `You know ${w.know.length === 1 ? w.know[0].name : w.know.length + " people"}` : "", w.team.length ? `${w.team.length} on the hiring team` : ""].filter(Boolean).join(" · ");
    return `<div class="strip"><div class="eyebrow">Your way in${w.know.length ? " · from your LinkedIn import" : ""}</div><div class="row wrap-row" style="gap:16px;margin-top:8px"><span class="row" style="gap:0">${all.slice(0, 3).map(h.ava).join("")}</span><span class="grow t-body-14">${esc(line)}</span>${btn(`Reach out · ${all.length}`, { a: "people", id: j.id })}</div></div>`;
  }
  const L = { status: "idle", jobs: [], failed: [], at: null, page: 1, filters: "" };
  const PER_PAGE = 20;

  async function load() {
    if (L.status === "loading") return;
    L.status = "loading"; L.failed = []; h.render();
    const res = await Promise.allSettled(BOARDS.map(([src, token, name]) => SOURCES[src](token, name)));
    L.jobs = res.flatMap((r) => (r.status === "fulfilled" ? r.value : []));
    L.failed = res.map((r, i) => (r.status === "rejected" ? BOARDS[i][2] : null)).filter(Boolean);
    L.at = new Date(); L.status = L.jobs.length ? "ready" : "error"; h.render();
  }
  const ensure = () => { if (L.status === "idle") setTimeout(load, 0); };

  const find = (id) => L.jobs.find((j) => j.id === id) || h.S().liveSaved[id];
  const initials = (s) => s.slice(0, 2).toUpperCase();
  const ago = (d) => { const a = age(d); return a ? `Posted ${a === "Today" ? "today" : a}` : "Date not stated"; };
  const pay = (j) => (j.salary ? `${money(j.salary.min)}–${money(j.salary.max)}` : "Salary not stated");
  const summary = (f) => [`<span class="ok">✓ ${f.fit} of ${f.rules.length} rules fit</span>`, f.miss ? `<span class="bad">✕ ${f.miss} ${f.miss === 1 ? "doesn’t" : "don’t"}</span>` : "", f.unknown ? `<span class="muted">${f.unknown} not stated</span>` : ""].filter(Boolean).join(" · ");

  function filtered() {
    const S = h.S();
    let list = S.liveTab === "saved" ? Object.values(S.liveSaved) : L.jobs.filter((j) => matchesTitle(j.title, S.titles));
    list = list.filter((j) => S.jobState[j.id] !== "hidden");
    const q = S.query.trim().toLowerCase();
    if (q) list = list.filter((j) => `${j.title} ${j.company} ${j.location}`.toLowerCase().includes(q));
    const rows = list.map((j) => ({ j, f: fitFor(j, S, h.visaOn()) }));
    const newest = (a, b) => new Date(b.j.posted) - new Date(a.j.posted);
    return rows.sort(S.liveSort === "Most rules fit" ? (a, b) => b.f.fit - a.f.fit || a.f.miss - b.f.miss || newest(a, b) : newest);
  }

  const card = ({ j, f }) => `<article class="panel jobcard" data-a="liveopen" data-v="${esc(j.id)}">
    <div class="row" style="align-items:flex-start;gap:16px"><button class="opener grow" data-a="liveopen" data-v="${esc(j.id)}">${mono(initials(j.company), j.company)}<span class="grow"><span class="t-heading-16" style="display:block">${esc(j.title)}</span><span class="t-body-14 muted" style="display:block;margin-top:4px">${esc(j.company)}</span></span></button>
      <div class="row">${btn(h.S().liveSaved[j.id] ? "Saved ✓" : "Save", { a: "livesave", v: j.id })}${btn("Not interested", { a: "livehide", v: j.id, cls: "ghost u" })}</div></div>
    <p class="meta t-body-14">${esc([j.location || "Location not stated", pay(j), ago(j.posted)].join(" · "))}</p>${h.known(j.company).length ? `<p class="way t-body-14">Your way in: <b>you know ${h.known(j.company).length === 1 ? esc(h.known(j.company)[0].name) : h.known(j.company).length + " people"}</b></p>` : ""}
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

  function jobsView() {
    ensure();
    const S = h.S(), rows = L.status === "ready" || S.liveTab === "saved" ? filtered() : [];
    const state = L.status === "idle" || L.status === "loading" ? `<div class="panel" role="status">Loading real postings from ${BOARDS.length} company job boards…</div>`
      : L.status === "error" ? `<div class="panel"><h3 class="t-heading-16">Couldn’t load live jobs</h3><p class="t-body-14 muted" style="margin-top:8px">Check your internet connection, then try again.</p><div style="margin-top:16px">${btn("Try again", { a: "livereload", cls: "primary" })}</div></div>` : "";
    const filters = JSON.stringify([S.query, S.liveTab, S.liveSort, S.titles, S.level, S.exp, S.loc, S.salary, S.skills, S.auth]);
    if (filters !== L.filters) { L.filters = filters; L.page = 1; }
    const pages = Math.max(1, Math.ceil(rows.length / PER_PAGE));
    if (rows.length) L.page = Math.min(L.page, pages); // e.g. after hiding the last job on the last page
    const list = S.liveTab === "saved" || L.status === "ready"
      ? rows.slice((L.page - 1) * PER_PAGE, L.page * PER_PAGE).map(card).join("") || `<div class="panel"><h3 class="t-heading-16">${S.liveTab === "saved" ? "Nothing saved yet" : "No postings match"}</h3><p class="t-body-14 muted" style="margin-top:8px">${S.liveTab === "saved" ? "Live jobs you save show up here." : "Clear your search, or unselect job titles to see every job."}</p></div>`
      : state;
    return `<div class="wrap"><h1 class="t-heading-28">Jobs</h1>
      <p class="t-body-15 muted" style="margin-top:8px">Real postings from ${BOARDS.length} company job boards.${L.at ? ` Fetched at ${L.at.toLocaleTimeString([], { hour: "numeric", minute: "2-digit" })}.` : ""} <button class="link" data-a="livereload">Refresh</button></p>
      ${L.failed.length ? `<div class="banner warn"><span class="t-body-14">Couldn’t load: ${esc(L.failed.join(", "))}.</span></div>` : ""}
      <div class="row" style="padding-top:24px;gap:16px"><div class="grow"><input class="input" data-a="query" data-input placeholder="Search by role, company or location" value="${esc(S.query)}" aria-label="Search live jobs"></div><div class="sort-w">${select(["Newest", "Most rules fit"], S.liveSort, "livesort", "Sort")}</div></div>
      <div class="jobs-grid" style="margin-top:24px">
        <button class="btn rules-toggle" data-a="rulestoggle" aria-expanded="${!!h.ui().rulesOpen}">${h.ui().rulesOpen ? "Hide fit rules" : "Edit fit rules"}</button>
        <aside class="panel rules-panel ${h.ui().rulesOpen ? "open" : ""}"><h2 class="t-heading-16" style="margin-bottom:24px">Your fit rules</h2>${h.fitFields()}</aside>
        <section><div class="segmented">${[["all", "All"], ["saved", `Saved · ${Object.keys(S.liveSaved).length}`]].map(([k, l]) => `<button class="tab ${S.liveTab === k ? "active" : ""}" data-a="livetab" data-v="${k}">${l}</button>`).join("")}</div>
          <p class="t-body-14 muted" style="padding-top:12px">${L.status === "ready" || S.liveTab === "saved" ? `${rows.length} posting${rows.length === 1 ? "" : "s"}. Anything a posting doesn’t say shows as “not stated”.` : ""}</p>
          <div class="stack" style="margin-top:16px">${list}</div>
          ${pager(rows.length, pages)}</section>
      </div></div>`;
  }

  function detailView(id) {
    const S = h.S(), j = find(id);
    if (!j) { ensure(); return `<div class="wrap"><a class="back t-body-14" href="#/jobs">← Back</a><div class="panel" style="margin-top:16px">${L.status === "ready" ? "This posting is no longer on the company’s board." : L.status === "error" ? "Couldn’t load live jobs. Go back and try again." : "Loading the posting…"}</div></div>`; }
    const f = fitFor(j, S, h.visaOn()), named = skillsIn(j.text);
    const mine = new Set([...S.onb.skills, ...(S.onb.skills.includes("Component library") ? ["Design systems"] : []), ...(S.onb.skills.includes("Accessibility") ? ["Accessibility (WCAG)"] : [])]);
    const has = named.filter((n) => mine.has(n)), not = named.filter((n) => !mine.has(n));
    const asking = S.opened.some((o) => o.id === j.id), isApplied = S.apps.some((a) => a.id === j.id + "-app");
    const li = (q) => `https://www.linkedin.com/search/results/people/?keywords=${encodeURIComponent(q)}`;
    const tiles = (arr, mark) => (arr.length ? `<div class="items">${arr.map((n) => `<span class="tile">${mark} ${esc(n)}</span>`).join("")}</div>` : `<p class="t-body-14 muted">None found.</p>`);
    return `<div class="wrap"><div class="row between"><a class="back t-body-14" href="#/jobs">← Back</a><span class="eyebrow">Live posting · ${esc(ago(j.posted))}</span></div>
      <div class="two job-two" style="margin-top:8px">
        <article class="panel posting">
          <div class="row wrap-row" style="gap:16px">${mono(initials(j.company), j.company)}<h1 class="t-heading-20 grow">${esc(j.title)}</h1>${btn(S.liveSaved[j.id] ? "Saved ✓" : "Save", { a: "livesave", v: j.id })}${btn("Apply on company site ↗", { a: "liveapply", v: j.id })}</div>
          <p class="t-body-14 muted" style="margin-top:16px">${esc([j.company, j.location || "Location not stated", j.workplace, pay(j)].filter(Boolean).join(" · "))}</p>
          ${isApplied ? `<div class="banner"><span class="t-body-14-m">Marked as applied. It’s in Applied.</span></div>` : asking ? `<div class="banner"><div class="grow"><div class="t-body-14-m">Did you apply to ${esc(j.company)}?</div><div class="t-body-14 muted">You opened the company site.</div></div>${btn("Yes, mark applied", { a: "markapplied", v: j.id, cls: "primary" })}${btn("Not yet", { a: "dismiss", v: j.id })}</div>` : ""}
          ${knowBlock(j)}
          <div class="strip"><div class="eyebrow">Search LinkedIn in your own account</div><div class="row wrap-row" style="margin-top:8px"><a class="btn" style="text-decoration:none" target="_blank" rel="noopener noreferrer" href="${li(j.company + (isDesign(j.title) ? " design" : " " + j.title.split(/[,(\-–]/)[0].trim()))}">${isDesign(j.title) ? "Design team" : "People in similar roles"} ↗</a><a class="btn" style="text-decoration:none" target="_blank" rel="noopener noreferrer" href="${li(j.company + " recruiter")}">Recruiters ↗</a></div></div>
          ${teamBlock(j)}
          <div class="divider" style="margin:16px -24px 0"></div>
          <div class="live-text t-body-15">${esc(j.text)}</div></article>
        <aside class="panel side-fit">
          <div class="side-scroll skill-groups"><h2 class="t-heading-20">Does this job fit you?</h2><p class="t-body-14-m" style="margin-top:8px">${summary(f)}</p>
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
    livereload: () => { L.status = "idle"; load(); },
    livetab: (el) => { h.S().liveTab = el.dataset.v; h.render(); },
    livepage: (el) => { L.page = Number(el.dataset.v); h.render(); const top = document.querySelector(".jobs-grid"); top?.scrollIntoView({ block: "start" }); document.querySelector('.pager [aria-current="page"]')?.focus({ preventScroll: true }); },
    livesort: (el) => { h.S().liveSort = el.value; h.render(); },
    liveopen: (el) => h.go("live/" + el.dataset.v),
    livesave: (el) => { const S = h.S(), id = el.dataset.v, j = find(id); if (S.liveSaved[id]) delete S.liveSaved[id]; else if (j) S.liveSaved[id] = j; h.render(); },
    livehide: (el) => { const S = h.S(), id = el.dataset.v; S.jobState[id] = "hidden"; h.setUndo(() => { delete S.jobState[id]; }); h.toast("Job hidden.", true); },
    liveapply: (el) => { const S = h.S(), j = find(el.dataset.v); if (!j?.url) return h.toast("This posting has no safe link."); window.open(j.url, "_blank", "noopener,noreferrer"); if (!S.opened.some((o) => o.id === j.id)) S.opened.push({ id: j.id, company: j.company, title: j.title }); h.render(); },
  };

  // Today's list: your titles, most rules fit first.
  function top(n) {
    ensure();
    const S = h.S();
    const rows = L.jobs.filter((j) => matchesTitle(j.title, S.titles) && S.jobState[j.id] !== "hidden").map((j) => ({ j, f: fitFor(j, S, h.visaOn()) }))
      .sort((a, b) => b.f.fit - a.f.fit || a.f.miss - b.f.miss || new Date(b.j.posted) - new Date(a.j.posted)).slice(0, n)
      .map(({ j, f }) => ({ j, summary: summary(f) }));
    return { rows, status: L.status, at: L.at?.toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }) };
  }

  // Newest postings for your titles.
  function newest(n) {
    const S = h.S();
    return L.jobs.filter((j) => matchesTitle(j.title, S.titles) && S.jobState[j.id] !== "hidden")
      .sort((a, b) => new Date(b.posted) - new Date(a.posted)).slice(0, n);
  }
  // Posted within the last `hours` for your job titles, newest first.
  // A date with no time only counts in windows of days, and not when it's dated today (no hour to show).
  function recent(hours) {
    const S = h.S();
    return L.jobs.filter((j) => {
      const dateOnly = /^\d{4}-\d{2}-\d{2}$/.test(String(j.posted));
      if (dateOnly && (hours <= 24 || age(j.posted) === "Today")) return false;
      return Date.now() - new Date(j.posted) <= hours * 36e5 && matchesTitle(j.title, S.titles) && S.jobState[j.id] !== "hidden";
    }).sort((a, b) => new Date(b.posted) - new Date(a.posted));
  }
  const loadState = () => L.status;

  return { jobsView, detailView, actions, find, top, newest, recent, loadState };
}
