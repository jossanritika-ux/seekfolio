import * as D from "./data.js";
import { createLive, matchesTitle, skillsOf, skillsIn, BOARDS } from "./live.js";
import { passesDealBreakers } from "./deal-breakers.js";
import { logoImg } from "./logos.js";
import { countryName, filterCountries } from "./job-fields.js";
import { bubbles, togglePause, restoreRails } from "./bubbles.js";
import { ladder, ladderText } from "./today-ladder.js";
import { createAssistant } from "./assistant.js";
import { createAccount } from "./account.js";
import { api, DEV_EMAIL } from "./api.js";
import { session } from "./session.js";
import { isDemo, googleSignInOffered } from "./demo.js";
import { extractText, guessProfile, ERRORS } from "./resume-parse.js";
import { createSync, applyRules, applySaved, mergeFound, resumeCut } from "./sync.js";
import { createAppSync, shortDate, daysSince } from "./applications.js";
import { setPendingTerms } from "./consent.js";
import "./scroll.js";
import { findSkillsLine, moveUps, moveUpsBy, emptyNote } from "./tailor-lines.js";
import { createKeywords, groupKeywords, keywordAsks, keywordScore, keywordCountLine } from "./tailor-keywords.js";
import { TAILOR_PATTERNS, tailorSkillsIn } from "./skill-patterns.js";
import { schoolsOf, employersOf, searchLinks } from "./linkedin-search.js";
import { footerHtml } from "./site-footer.js";
import { renderSlide } from "./onboarding-slides.js";
import { resumeMarkup, resumeDocHtml, repairLines, RESUME_DOC_CSS } from "./resume-layout.js";
import { FIT_CLEAR, fitPinned } from "./fit-layout.js";
import "./analytics.js";

/* ---------------- state ---------------- */
const KEY = "seekfolio-prototype-v2";
const fresh = () => ({
  titles: { "Product Designer": true, "UX Designer": true, "UX/UI Designer": false, "Design Consultant": false },
  level: "Senior", exp: "5 years", loc: "Remote or hybrid", country: "", region: "", city: "", salary: "$150,000", auth: D.AUTH[0], h1b: false,
  skills: { Figma: true, "Design systems": false, Prototyping: false, "Accessibility (WCAG)": false, "Usability testing": false },
  more: false, moreRules: { onsite: false, nosalary: false, agency: false },
  jobState: {}, tab: "New", sort: "Newest", query: "", filters: { "Work setup": "", Posted: "" }, openFilter: null,
  tailor: { skills: {}, status: {}, edits: {}, lineEdits: {}, hl: true, editing: null },
  cover: { length: "Short", tone: "Warm", hl: { "Accessibility (WCAG)": true, "Design systems": true, Prototyping: false }, approved: false, edits: {} },
  apps: JSON.parse(JSON.stringify(D.SEED_APPS)),
  prompts: { lumen: true, fernway: true, northstar: true }, opened: [], snoozed: {},
  prefs: { askApply: true }, applyWith: "tailored", showVisa: false, gmail: true, gmailSend: true, lookups: {}, addedPeople: {}, messages: [], compose: null, closedDismissed: {}, versionsDeleted: {}, addingLink: false,
  links: [{ label: "Portfolio", url: "ritikajossan.design", note: "Password: shared on request", def: true }, { label: "Case study", url: "ritikajossan.design/outline-ds", note: "" }],
  onb: { file: false, resumeLines: null, err: "", profile: { name: "Ritika Jossan", title: "Product Designer", loc: "Seattle, WA", years: "5 years", site: "ritikajossan.design", email: "ritika.jossan@example.com" }, skills: [...D.SKILLS_FOUND], newSkill: "", setup: { Remote: true, Hybrid: true, "On-site": false } },
  week: { replies: 2, interviews: 1 }, current: "northstar", profileTab: "fit",
  stash: {}, target: null, mode: "demo", liveTab: "all", liveSort: "Newest", liveSaved: {},
});
let S;
const renamed = (text) => [["maya.chen@gmail.com", "ritika.jossan@example.com"], ["mayachen.design", "ritikajossan.design"], ["Maya_Chen", "Ritika_Jossan"], ["Maya Chen", "Ritika Jossan"], ["Thanks, Maya", "Thanks, Ritika"], ["Thanks,\\nMaya", "Thanks,\\nRitika"], ["Sincerely,\\nMaya", "Sincerely,\\nRitika"]].reduce((t, [from, to]) => t.split(from).join(to), text);
// An earlier visit may have kept an imported Connections.csv (`conn`) in this browser. It was never uploaded; it is dropped here.
try { const { conn, liNone, ...rest } = JSON.parse(localStorage.getItem(KEY) || "{}"); S = { ...fresh(), ...JSON.parse(renamed(JSON.stringify(rest))) }; if (conn !== undefined) localStorage.setItem(KEY, JSON.stringify(rest)); } catch { S = fresh(); }
if (S.loc === "Seattle / Hybrid") S.loc = "Hybrid"; // saved before the Location option lost its city
// Sample fields a real account starts without. `blank` marks a browser whose samples were removed, so the dev user
// (or a signed-out visit) on the same browser gets them back.
function blankSamples() {
  if (S.blank) return;
  Object.assign(S, { apps: [], week: { replies: 0, interviews: 0 }, prompts: {}, links: [], gmail: false, blank: true, onb: { ...S.onb, skills: [], profile: { name: "", title: "", loc: "", years: "", site: "", email: "" } } });
}
function restoreSamples() {
  if (!S.blank) return;
  const f = fresh();
  Object.assign(S, { apps: f.apps, week: f.week, prompts: f.prompts, links: f.links, gmail: f.gmail, onb: f.onb });
  delete S.blank;
}
let ui = { modal: null, sheet: null, toast: null, demo: false, prog: 0, findTimer: null };
// A signed-in account's resume lines live on the server and are fetched on every load, never kept in this browser.
const save = () => localStorage.setItem(KEY, JSON.stringify(real() ? { ...S, onb: { ...S.onb, resumeLines: null } } : S));

/* ---------------- helpers ---------------- */
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
const btn = (label, { cls = "", a = "", v = "", id = "", dis = false } = {}) =>
  `<button class="btn ${cls}" data-a="${a}" data-v="${esc(v)}" data-id="${esc(id)}" ${dis ? "disabled" : ""}>${esc(label)}</button>`;
// A live job's logo domain, from the loaded list (empty when the job is not loaded, so initials show).
const logoOf = (id) => live.find(String(id || "").replace(/-app$/, ""))?.logoDomain || "";
const mono = (t, company = "", domain = "") => { const img = logoImg(company, domain); return `<span class="mono ${img ? "has-logo" : ""}" ${img ? `role="img" aria-label="${esc(company)} logo"` : ""}>${esc(t)}${img}</span>`; };
const match = ([k, t]) => `<span class="match ${k}">${esc(t)}</span>`;
const check = (on, label, a, v) => `<button class="check-row" role="checkbox" aria-checked="${!!on}" data-a="${a}" data-v="${esc(v)}"><span class="check ${on ? "on" : ""}"></span><span class="t-body-14">${esc(label)}</span></button>`;
const select = (opts, val, a, label) => `<div class="dd"><button type="button" class="select dd-btn" data-a="ddtoggle" data-v="${a}" aria-haspopup="listbox" aria-expanded="${ui.dd === a}" aria-label="${esc(label)}: ${esc(val)}">${esc(val)}</button>${ui.dd === a ? `<div class="dd-list" role="listbox" aria-label="${esc(label)}">${opts.map((o) => `<button type="button" class="dd-opt" role="option" aria-selected="${o === val}" data-a="ddpick" data-for="${a}" data-v="${esc(o)}">${esc(o)}</button>`).join("")}</div>` : ""}</div>`;
// Country, State and City filters: look like `select`, but when open the button becomes a text box that filters the list as you type.
// Options come from the loaded jobs. Focus stays in the box; the arrow keys move the highlighted option.
// `off` greys the button out (State and City need a country first).
const combo = (key, label, noun, all, cur, off = false) => {
  const val = cur ? (key === "country" ? countryName(cur) : cur) : all[0].name;
  if (off || ui.dd !== key) return `<div class="dd"><button type="button" class="select dd-btn" data-a="ddtoggle" data-v="${key}" aria-haspopup="listbox" aria-expanded="false" aria-label="${label}: ${esc(val)}" ${off ? "disabled" : ""}>${esc(val)}</button></div>`;
  const shown = filterCountries(all, ui.ddq), at = Math.min(ui.ddi || 0, shown.length - 1);
  return `<div class="dd"><input type="text" class="select" role="combobox" aria-expanded="true" aria-controls="dd-${key}" aria-autocomplete="list" aria-label="${label}" ${shown.length ? `aria-activedescendant="dd-${key}-${at}"` : ""} autocomplete="off" spellcheck="false" placeholder="${esc(val)}" value="${esc(ui.ddq || "")}" data-a="ddsearch" data-input>
    <div class="dd-list" role="listbox" id="dd-${key}" aria-label="${label}">${shown.length ? shown.map((o, i) => `<button type="button" tabindex="-1" id="dd-${key}-${i}" class="dd-opt" role="option" aria-selected="${o.code === (cur || "")}" data-active="${i === at}" data-a="ddpick" data-for="${key}" data-v="${esc(o.code)}">${esc(o.name)}</button>`).join("") : `<div class="dd-opt" role="presentation">No matching ${noun}</div>`}</div></div>`;
};
const countrySelect = () => combo("country", "Country", "country", [{ code: "", name: "All countries" }, ...live.countries()], S.country);
const regionSelect = () => combo("region", "State", "state", [{ code: "", name: "All states" }, ...live.regions(S.country)], S.region, !S.country);
const citySelect = () => combo("city", "City", "city", [{ code: "", name: "All cities" }, ...live.cities(S.country, S.region)], S.city, !S.country);
const ev = (text, k) => `<span class="evidence ${{ s: "strong", r: "reworded", m: "missing" }[k]}">${esc(text)}<span class="mk">${D.MK[k]}</span></span>`;
const jobById = (id) => D.JOBS.find((j) => j.id === id);

/* ---------------- people you may know ---------------- */
const initialsOf = (n) => n.split(/\s+/).map((w) => w[0]).join("").slice(0, 2).toUpperCase();
const knowsAt = (j) => (real() ? [] : D.PEOPLE[j.id]?.know || []);
const wayText = (j) => (real() ? j.way.split(" · ").filter((s) => !s.startsWith("you know")).join(" · ") || "search alumni and ex-colleagues on LinkedIn" : j.way);
/* Illustrative contacts for demos: these people are made up. Only the Demo controls panel says so.
   They never carry an email address. */
const SAMPLE_NAMES = ["Sam Ortiz", "Priya Shah", "Alex Rivera", "Mina Kaur", "Jordan Lee", "Dev Thomas", "Nina Brooks", "Omar Haddad", "Grace Lin", "Theo Okafor"];
function samplePeople(j) {
  const start = [...j.company].reduce((n, c) => n + c.charCodeAt(0), 0);
  const field = /engineer|developer/i.test(j.title) ? "Engineering" : /design/i.test(j.title) ? "Design" : "Product";
  const person = (k, title, extra) => { const name = SAMPLE_NAMES[(start + k) % SAMPLE_NAMES.length]; return { id: "s" + k, ini: initialsOf(name), name, title, where: "Seattle", imported: true, ...extra }; };
  return {
    know: [person(0, field === "Design" ? "Product Designer" : field === "Engineering" ? "Software Engineer" : "Product Manager", { degree: "1ST" }), person(1, "Program Manager", { degree: "1ST" })],
    team: [person(2, "Recruiter", { tag: "RECRUITER" }), person(3, `${field} Manager`, { tag: "HIRING MANAGER" }), person(4, `${field} Director`, { tag: "TEAM" })],
  };
}
const liveWay = (j) => (real() ? { know: [], team: [] } : samplePeople(j));
const anyJob = (id) => { const j = jobById(id); if (j) return j; const l = live.find(id) || (S.target?.id === id ? S.target : null); return l && { ...l, live: true, meta: "" }; };
const currentJob = () => anyJob(S.current) || jobById("northstar");
const jobPath = (id) => (jobById(id) ? "job/" : "live/") + id;
// LinkedIn searches for a company, built here and opened in the user's own LinkedIn account. A signed-in account gets its schools and
// past employers from its own resume lines; the demo uses the sample resume's.
const DEMO_BACKGROUND = { schools: ["University of Washington"], employers: ["Outline Systems"] };
const background = () => (real() ? { schools: schoolsOf(ownLines()), employers: employersOf(ownLines()) } : DEMO_BACKGROUND);
// An account that has not agreed to keeping its resume text must tick this before it can add one (see readResume).
const RESUME_CONSENT = "Store the text of my resume on my account so it is here when I sign in and so SeekFolio can tailor it. I can delete it any time in Settings.";
const resumeGate = () => real() && sync.consentKnown() && !sync.hasConsent("resume_storage");
const resumePick = (label, cls = "primary") => {
  const file = `<label class="btn file-btn ${cls}">${label}<input type="file" class="sr-only" accept=".pdf,.docx,application/pdf,application/vnd.openxmlformats-officedocument.wordprocessingml.document" data-a="resumefile" data-change></label>`;
  return resumeGate() ? `<div style="display:flex;flex-direction:column;gap:8px;align-items:flex-start">${check(!!ui.resumeTick, RESUME_CONSENT, "resumetick", "")}${ui.resumeTick ? file : btn(label, { cls, dis: true })}</div>` : file;
};
const resumeNote = () => (ui.note ? `<p class="t-body-14" style="margin-top:8px" role="status">${esc(ui.note)}</p>` : "");
// The sign-in boxes on the welcome screen: both must be ticked before a sign-in button works (the tick is
// remembered for the account that signs in next, see consent.js).
const agree = () => (ui.agree ||= { age: false, terms: false });
async function readResume(file) {
  if (!file) return;
  if (resumeGate() && !ui.resumeTick) { S.onb.err = "Tick the box to store your resume first."; render(); return; }
  ui.reading = true; S.onb.err = ""; ui.note = ""; render();
  try {
    const { lines } = await extractText(file), { skills, ...found } = guessProfile(lines, [...D.SKILLS_FOUND, ...D.SKILLS, ...D.TAILOR_SKILLS.map(([s]) => s)]);
    const all = [...skills, ...skillsIn(lines.join("\n"))].filter((s, i, a) => a.findIndex((x) => x.toLowerCase() === s.toLowerCase()) === i);
    // First-time onboarding fills everything from the file; an account that already has details keeps them.
    if (real() && !sync.required()) { Object.assign(S.onb, { file: file.name, resumeLines: lines }); mergeFound(S, found, all); }
    else Object.assign(S.onb, { file: file.name, resumeLines: lines, profile: found, skills: all });
    ui.fromServer = false; sync.pushProfile(S);
    let stored = true;
    if (resumeGate()) { try { await sync.grant("resume_storage"); } catch { stored = false; ui.note = "Couldn’t save your choice, so your resume was not stored. Try again."; } }
    if (stored) { sync.pushResume(S); if (resumeCut(S)) ui.note = "Your resume was long, so only the first part was saved."; }
  } catch (e) { S.onb.err = e.code ? e.message : ERRORS.unreadable; }
  ui.reading = false; render();
}
/* A real account (signed in, not the dev user) never sees the sample person, applications, messages or stats. */
const real = () => sync.real();
const acctInitial = () => (sync.email() || "?")[0].toUpperCase();
// A real account's dates are the actual time (ISO, shown with shortDate); the sample account keeps its story's "Dec 4".
const stamp = () => (real() ? new Date().toISOString() : "Dec 4");
// A changed application: a real account's goes to the server (applications.js); the sample's stays here.
const appChanged = (a) => { if (real()) appSync.save(a); };
const meMail = () => (real() ? sync.email() : "ritika.jossan@example.com");
const signoff = () => (real() ? "" : "\nRitika");
const jobStatus = (j) => S.jobState[j.id] || j.status;
const route = () => (location.hash.replace(/^#\/?/, "") || "today").split("/");
const go = (h) => { location.hash = "#/" + h; };
// The Tailor page's posting keywords, fetched once per job and kept for the session (tailor-keywords.js).
const keywords = createKeywords({ get: (path, opts) => api.get(path, opts), onReady: () => { if (route()[0] === "tailor") render(); } });
const toast = (msg, undo) => { ui.toast = { msg, undo }; render(); clearTimeout(toast.t); toast.t = setTimeout(() => { ui.toast = null; render(); }, 3500); };
const download = (name, text, type = "application/msword") => {
  const a = document.createElement("a"); a.href = URL.createObjectURL(new Blob([text], { type })); a.download = name; a.click();
};

const printDoc = (title, body, css = "body{font:14px/1.6 Arial,sans-serif;margin:48px}h1{font-size:20px}p{margin:6px 0}") => {
  const f = document.createElement("iframe"); f.style.cssText = "position:fixed;right:0;bottom:0;width:0;height:0;border:0";
  document.body.appendChild(f); const d = f.contentWindow.document;
  d.open(); d.write(`<html><head><title>${esc(title)}</title><style>${css}</style></head><body>${body}</body></html>`); d.close();
  setTimeout(() => { f.contentWindow.focus(); f.contentWindow.print(); setTimeout(() => f.remove(), 1500); }, 200);
};
const resumeName = () => { const j = currentJob(), who = real() ? "Resume" : "Ritika Jossan – Resume"; return tailorInfo().state === "done" && (!S.tailor.job || S.tailor.job === j.id) ? `${who} – ${j.company}` : who; };
// The downloads use the preview's structure (resume-layout.js): name, headline, contact, headings, bold roles, bullet lists.
const resumeHtml = () => resumeDocHtml(resumeText(), ownLines() ? {} : { name: "Ritika Jossan", named: false });
const letterHtml = () => Object.values(coverText()).map((l) => `<p>${esc(l)}</p>`).join("");

/* ---------------- tailoring logic ---------------- */
// For a live posting, suggestions only reword lines already in the resume, using skills the posting names.
const REWORDS = [
  ["Interaction design", 4, "Interaction design: designed complex product workflows."],
  ["Prototyping", 5, "Prototyping: explored product ideas with prototypes in Figma."],
  ["Usability testing", 6, "Usability testing: used it to inform product decisions."],
  ["Design systems", 7, "Design systems: maintained a shared component library for product teams."],
  ["Accessibility (WCAG)", 8, "Accessibility: collaborated with engineers on accessible product interfaces."],
  ["B2B SaaS", 12, "B2B SaaS: designed workflows for B2B SaaS products."],
];
const IN_RESUME = ["Figma", "Cross-functional collaboration", ...REWORDS.map(([s]) => s)];
// A signed-in account tailors its own uploaded lines. The canned rewordings fit only the sample resume, so they are not used there.
const ownLines = () => (real() && S.onb.resumeLines?.length ? S.onb.resumeLines : null);
const baseLines = () => ownLines() || D.RESUME_LINES;
// A signed-in account that never added a resume (it finished onboarding before upload existed) has nothing to tailor.
const needsResume = () => real() && !ownLines();
const resumePrompt = (cls = "") => `<p class="t-body-14" role="status">${ui.reading ? "Reading your resume…" : "Add your resume to tailor it for this job."}</p>${S.onb.err ? `<p class="t-body-14" role="alert">${esc(S.onb.err)}</p>` : ""}${resumeNote()}<div class="foot-actions">${resumePick("Upload resume", cls)}</div>`;
const SKILL_LINE = D.RESUME_LINES.length - 1;
const lineHint = (l) => (l.length > 48 ? l.slice(0, 48).trimEnd() + "…" : l);
function kit() {
  const j = currentJob(), own = ownLines();
  if (!j.live) return own ? { changes: [], ask: [] } : { changes: D.CHANGES, ask: D.TAILOR_SKILLS };
  // An uploaded resume is matched on the wider tailoring list, on the posting's text when it is loaded (else the list's signals) and on the resume's lines.
  const text = live.textFor(j), mentions = own ? tailorSkillsIn : skillsIn;
  const named = own ? TAILOR_PATTERNS.map(([n]) => n).filter((n) => skillsOf(j).includes(n) || (text && tailorSkillsIn(text).includes(n))) : skillsOf(j);
  const inResume = own ? tailorSkillsIn(own.join("\n")) : IN_RESUME, skillAsk = named.filter((n) => !inResume.includes(n)).map((n) => [n, "Named in the posting"]);
  // The posting's keywords (an uploaded resume only, once they have loaded): the ones the resume lacks join the questions.
  const kws = keywords.peek(j, own), kw = kws && groupKeywords(kws, own);
  const ask = kw ? [...skillAsk, ...keywordAsks(kw.missing, named, tailorSkillsIn)] : skillAsk;
  const sl = own ? findSkillsLine(own, mentions) : { at: SKILL_LINE, head: "", sep: " · ", items: D.RESUME_LINES[SKILL_LINE].split(" · ") };
  // An uploaded resume has no canned rewordings. Its lines that name the posting's keywords (else its skills) are offered earlier in their own section.
  const changes = own
    ? (kws ? moveUpsBy(own, keywordScore(kws), sl ? sl.at : -1) : moveUps(own, named, mentions, sl ? sl.at : -1)).map(({ line, with: to }) => ({ id: `lvmove${line}-${to}`, skill: "Line order", line, with: to, after: own[to], note: `Swaps two lines of the same section so this one, which names ${kws ? "keywords" : "skills"} the posting asks for, comes first (it trades places with “${lineHint(own[line])}”). No line is added, deleted or reworded.` }))
    : REWORDS.filter(([skill]) => named.includes(skill)).map(([skill, line, after]) => ({ id: "lv" + line, skill, line, after, note: "The posting names this. Uses experience already in your resume." }));
  const done = { changes, ask, named, shown: named.length - skillAsk.length, skillsLine: !!sl, live: true, kw };
  if (!sl) return done;
  const have = sl.items, first = have.filter((s) => mentions(s).some((n) => named.includes(n))), added = ask.map(([s]) => s).filter((s) => S.tailor.skills[s] === "have");
  const after = sl.head + [...first, ...have.filter((s) => !first.includes(s)), ...added].join(sl.sep);
  if (after !== baseLines()[sl.at]) changes.push({ id: "lvskills", skill: "Skills order", line: sl.at, after, note: added.length ? "Puts the posting’s skills first and adds the ones you confirmed." : "Puts the skills this posting names first." });
  return done;
}
// Each job keeps its own tailoring and cover letter.
function useJob(id) {
  if (S.tailor.job === id) return;
  if (S.tailor.job) S.stash[S.tailor.job] = { t: S.tailor, c: S.cover };
  else if (!S.stash[id]) return;
  const kept = S.stash[id], blank = fresh();
  S.tailor = kept?.t || blank.tailor; S.cover = kept?.c || blank.cover;
}
const visibleChanges = () => kit().changes.filter((c) => !c.requires || S.tailor.skills[c.requires] === "have");
const chStatus = (c) => S.tailor.status[c.id] || "waiting";
const tailorInfo = () => {
  const ch = visibleChanges(), done = ch.filter((c) => chStatus(c) !== "waiting").length;
  const req = 6 + ch.filter((c) => c.required && ["accepted", "edited"].includes(chStatus(c))).length;
  const pendingSkills = kit().ask.filter(([s]) => !S.tailor.skills[s]).length;
  const any = done > 0 || Object.keys(S.tailor.skills).length > 0;
  const state = ch.length && done === ch.length ? "done" : any ? "part" : "none";
  return { ch, done, req, pendingSkills, state, left: ch.length - done };
};
const resumeText = () => {
  const { ch } = tailorInfo(), base = baseLines(), lines = [...base];
  for (const c of ch) {
    const st = chStatus(c);
    if (st !== "accepted" && st !== "edited") continue;
    if (c.with != null) lines[c.with] = base[c.line]; // a line-order change swaps two lines
    lines[c.line] = st === "accepted" ? c.after : S.tailor.edits[c.id];
  }
  return lines.map((l, i) => (S.tailor.lineEdits[i] != null ? S.tailor.lineEdits[i] : l));
};
// The change a line belongs to: its own line, or the other line of a swap.
const changeAt = (ch, i) => ch.find((x) => x.line === i || x.with === i);

/* Resume actions on a live posting */
function liveResume(j) {
  S.current = j.id; useJob(j.id); S.target = { id: j.id, company: j.company, title: j.title, location: j.location, signals: j.signals, text: live.textFor(j) };
  const t = tailorInfo(), apply = (cls) => btn("Apply on company site ↗", { a: "liveapply", v: j.id, cls });
  if (needsResume()) return resumePrompt("primary full");
  if (t.state !== "done") return `<p class="t-body-14">Your resume: <b>Original</b>${real() ? "" : " · Ritika_Jossan_Resume.docx"}</p><div class="foot-actions pair">${btn(t.state === "part" ? "Continue tailoring" : "Tailor resume", { a: "nav", v: "tailor", cls: "primary" })}${btn("Create cover letter", { a: "nav", v: "cover" })}</div>`;
  return `<p class="t-body-14"><b>Your tailored resume for this job is ready.</b> You apply on ${esc(j.company)}’s site.</p><div class="foot-actions">${apply("primary full")}${btn("View", { a: "viewresume", cls: "sm" })}${btn("Word", { a: "dlresume", cls: "sm" })}${btn("PDF", { a: "pdfresume", cls: "sm" })}${btn("Edit resume", { a: "nav", v: "tailor", cls: "sm span" })}${btn("Create cover letter", { a: "nav", v: "cover", cls: "sm span2" })}</div>`;
}

/* ---------------- shell ---------------- */
const header = (cur) => `
<header class="header">
  <a class="logo" href="#/today"><img src="assets/logo-mark.svg" alt=""><span>Seek<b>Folio</b></span></a>
  <nav class="nav" aria-label="Main navigation">
    ${["Today", "Jobs", "Applied", "Profile"].map((t) => `<a class="tab ${cur === t.toLowerCase() ? "active" : ""}" href="#/${t.toLowerCase()}" style="text-decoration:none">${t}</a>`).join("")}
  </nav>
  <div class="header-right">${real() ? `<button class="avatar" aria-label="Your profile" data-a="nav" data-v="profile">${esc(acctInitial())}</button>` : `<button class="avatar" aria-label="Ritika Jossan profile" data-a="nav" data-v="profile">RJ</button>`}</div>
</header>`;

const visaOn = () => S.auth !== D.AUTH[0];
const salFloor = () => parseInt(S.salary.replace(/\D/g, ""), 10);
const salUpper = (j) => parseInt((j.meta.match(/\$\d+k–\$(\d+)k/) || [0, 999])[1], 10) * 1000;
const titleOk = (j) => matchesTitle(j.title, S.titles);
const ruleInfo = (j) => {
  let fit = j.rules.startsWith("All") ? 5 : parseInt(j.rules), total = j.rules.startsWith("All") ? 5 : parseInt(j.rules.split(" of ")[1]);
  const misses = j.miss ? [j.miss] : [];
  if (visaOn() && j.sponsor) { total++; if (j.sponsor === "says" || (j.sponsor === "past" && S.h1b)) fit++; else misses.push(j.sponsor === "no" ? "Says no sponsorship" : "Sponsorship not stated"); }
  return { fit, total, misses };
};
const visaNote = (j) => !visaOn() || !j.sponsor ? "" : { says: "Sponsors H-1B · says so in the posting", past: "Past H-1B filings · public records", no: "Posting says no sponsorship", unknown: "Posting doesn’t mention sponsorship" }[j.sponsor];
const visaHidden = (j) => visaOn() && j.sponsor && !(j.sponsor === "says" || (j.sponsor === "past" && S.h1b));
// A sample job in the shape the deal-breakers read: its pay and work setup are in `meta`.
const sampleShape = (j) => ({ company: j.company, location: j.meta, salary: /\$\d+k/.test(j.meta) ? {} : null });
const jobsFor = (tab) => {
  const map = { New: "new", Saved: "saved", "In progress": "progress" };
  let l = D.JOBS.filter((j) => jobStatus(j) === map[tab] && titleOk(j) && passesDealBreakers(sampleShape(j), S.moreRules));
  if (tab === "New") l = l.filter((j) => salUpper(j) >= salFloor());
  return l;
};
// Each person keeps the same soft colour everywhere, picked from their initials.
const tone = (ini) => (ini.charCodeAt(0) * 31 + (ini.charCodeAt(1) || 0)) % 7;
const ava = (p) => `<span class="ava tone-${tone(p.ini)}" aria-hidden="true">${esc(p.ini)}</span>`;

/* ---------------- screens ---------------- */
// The "Popping up now" row (today-ladder.js): the step the server picked, or the same steps over the whole list.
function bubbleRow() {
  const served = live.todayPopping(), { step, items } = served || ladder(live.recent, S), { span, note } = ladderText(step, S);
  return bubbles(items.slice(0, 24), { esc, mono, ready: served ? served.ready : live.loadState() === "ready", span, note });
}

function today() {
  const prompts = [];
  if (S.prompts.lumen) prompts.push(`
    <div class="todo">${mono("LH", "Lumen Health")}<div class="grow">
      <div class="t-heading-16">Heard back from Lumen Health?</div>
      <div class="t-body-14 muted">Product Designer II · applied Nov 27, 7 days ago</div>
      <p class="t-body-14 muted hint" style="margin-top:12px">One tap updates the status. SeekFolio can’t see your inbox, so it asks.</p>
      <div class="row wrap-row" style="margin-top:16px">${["Interview", "Replied", "Rejected"].map((s) => btn(s, { a: "lumenstatus", v: s })).join("")}${btn("Nothing yet", { a: "dismiss", v: "lumen", cls: "ghost" })}</div>
    </div></div>`);
  if (S.prompts.fernway) prompts.push(`
    <div class="todo">${mono("F", "Fernway")}<div class="grow">
      <div class="t-heading-16">Follow up with Fernway? · day 6</div>
      <div class="t-body-14 muted">Senior Product Designer · you emailed their recruiter on Nov 28 · no reply marked</div>
      <div class="row wrap-row" style="margin-top:16px">${btn("Draft follow-up", { a: "followup", id: "fernway", cls: "primary" })}${btn("Snooze 3 days", { a: "dismiss", v: "fernway" })}${btn("Let it go", { a: "dismiss", v: "fernway", cls: "ghost" })}</div>
    </div></div>`);
  const asks = S.opened.filter((o) => !jobById(o.id)).map((o) => [o.id, o.company, o.company.slice(0, 2).toUpperCase(), "You opened the posting"]);
  asks.forEach(([id, co, m, sub]) => { prompts.push(`
    <div class="todo">${mono(m, co, logoOf(id))}<div class="grow">
      <div class="t-heading-16">Did you apply to ${esc(co)}?</div><div class="t-body-14 muted">${esc(sub)}</div>
      <div class="row wrap-row" style="margin-top:16px">${btn("Yes, mark applied", { a: "markapplied", v: id, cls: "primary" })}${btn("Not yet", { a: "dismiss", v: id })}${btn("Not interested", { a: "dismiss", v: id, cls: "ghost" })}</div>
    </div></div>`); });
  const top = live.todayTop(5), news = top.rows;
  const n = prompts.length;
  return `<div class="wrap">${account.importBanner()}
    <div class="row between" style="align-items:flex-start"><div><h1 class="t-display-40">${real() ? "Good morning" : "Good morning, Ritika"}</h1>
    <p class="t-body-15 muted" style="margin-top:8px">${real() ? new Date().toLocaleDateString(undefined, { weekday: "long", month: "short", day: "numeric" }) : "Thursday, Dec 4"} · ${n} thing${n === 1 ? "" : "s"} need${n === 1 ? "s" : ""} you today</p></div>
    <div class="weekpill"><span class="eyebrow">This week</span><span class="t-body-14">${S.week.replies} replies · ${S.week.interviews} ${real() ? "interviews" : "interview"}</span>${real() ? "" : `<span class="t-body-14 muted">↑ 1 vs last week</span>`}</div></div>
    ${bubbleRow()}
    <div class="today-grid"><div class="stack" style="margin:0">
      <section class="panel"><div class="row between"><h2 class="t-heading-20">Needs you · ${n}</h2><span class="eyebrow">Sorted by what gets a reply soonest</span></div>
        <div style="margin-top:24px">${prompts.join("") || `<p class="muted">${real() ? "Nothing needs you yet. Applications you track will show up here." : "Nothing needs you right now."}</p>`}</div></section>
      <section class="panel"><div class="row between"><h2 class="t-heading-20">${isDemo() && news.length ? `Top ${news.length} matches` : `Top matches${news.length ? ` · ${news.length}` : ""}`}</h2><a class="link" href="#/jobs">See all in Jobs →</a></div>
        <div style="margin-top:24px">${news.map(({ j, summary }) => { const w = liveWay(j); return `<div class="todo"><button class="row grow" style="text-align:left" data-a="liveopen" data-v="${esc(j.id)}">${mono(j.company.slice(0, 2).toUpperCase(), j.company, j.logoDomain)}<div class="grow"><div class="t-heading-16">${esc(j.company)} · ${esc(j.title)}</div><div class="row wrap-row t-body-14 muted" style="gap:16px;margin-top:4px"><span>${summary}</span>${w.know.length ? `<span>You know ${w.know.length} ${w.know.length === 1 ? "person" : "people"}</span>` : ""}</div></div></button>${btn(S.liveSaved[j.id] ? "Saved ✓" : "Save", { a: "livesave", v: j.id })}${btn("Not interested", { a: "livehide", v: j.id, cls: "ghost u" })}</div>`; }).join("") || `<p class="muted" role="status">${top.status === "ready" ? `No postings match your job titles.</p><div style="margin-top:16px">${btn("Expand filters to view jobs", { a: "liveall" })}</div><p>` : top.status === "error" ? "Couldn’t load live jobs. Check your connection." : "Loading real postings…"}</p>`}</div></section>    </div>
    <aside class="stack" style="margin:0">
      <section class="panel"><h2 class="t-heading-20">This week</h2>
        <div class="stat"><div><b>${S.week.replies}</b><span class="eyebrow">Replies</span></div><div><b>${S.week.interviews}</b><span class="eyebrow">${real() ? "Interviews" : "Interview"}</span></div><div><b>${S.apps.length}</b><span class="eyebrow">Applied</span></div></div>
        ${real() ? `<p class="t-body-14 muted" style="margin-top:24px">Your week fills in as you track applications.</p>` : `<p class="t-body-14 muted" style="margin-top:24px">Outreach sent for 4 of 6 applications. Counts come from your updates.</p>
        <p class="t-body-14 muted" style="margin-top:12px">Reached someone: 2 replies from 4 jobs. No outreach: 0 replies from 2 jobs.</p>`}</section>
      <section class="panel"><h2 class="t-heading-20">Working for you</h2>
        ${real() ? `<p class="t-body-14 muted" style="margin-top:16px">Nothing running yet. When you save a job or turn on alerts, you will see it here.</p>` : [["Gmail · sends only when you click", "Connected"], ["LinkedIn searches", "Open in your account"], [`Job sources · ${BOARDS.length} company boards`, top.at ? `Fetched ${top.at}` : "Loading"]].map(([a, b]) => `<div class="bul" style="margin-top:16px"><div class="t-body-14">${a}</div><div class="eyebrow">${b}</div></div>`).join("")}
        <a class="t-body-14" style="display:inline-block;margin-top:24px;text-decoration:none" href="#/profile/accounts">Manage in Profile → Connected accounts</a></section>
    </aside></div><p class="eyebrow" style="text-align:center;margin-top:48px">More replies, less busywork.</p></div>`;
}

/* ---------------- must-have skills ---------------- */
// A signed-in account with a resume picks from its own skills: the profile's, the ones its resume lines name and the ones it
// added. Without a resume it gets the profile's and the sample list; the demo keeps the sample list. At most 5 are ticked.
const MAX_MUST = 5, MAX_SKILL_LEN = 60;
const uniqueCi = (list) => list.filter((s, i, a) => s && a.findIndex((x) => x.toLowerCase() === s.toLowerCase()) === i);
const DEFAULT_SKILLS = JSON.stringify(fresh().skills);
function mustSkills() {
  const added = S.addedSkills || [], ticked = Object.keys(S.skills).filter((k) => S.skills[k]);
  if (!real()) return { own: false, found: D.SKILLS.length, list: uniqueCi([...D.SKILLS, ...added, ...ticked]) };
  const lines = ownLines();
  const mine = new Set(added.map((k) => k.toLowerCase()));
  const found = uniqueCi([...S.onb.skills, ...(lines ? tailorSkillsIn(lines.join("\n")) : D.SKILLS)]).filter((k) => !mine.has(k.toLowerCase()));
  return { own: !!lines, found: found.length, list: uniqueCi([...found, ...added, ...ticked]) };
}
const tickedCount = () => Object.values(S.skills).filter(Boolean).length;
const skillRow = (k, full) => {
  const on = !!S.skills[k], off = full && !on, mine = (S.addedSkills || []).some((x) => x.toLowerCase() === k.toLowerCase());
  return `<div class="row" style="gap:8px"><button class="check-row grow" role="checkbox" aria-checked="${on}" data-a="skill" data-v="${esc(k)}" ${off ? "disabled" : ""}><span class="check ${on ? "on" : ""}"></span><span class="t-body-14">${esc(k)}</span></button>${mine ? `<button class="btn ghost sm" data-a="fitskilldel" data-v="${esc(k)}" aria-label="Remove ${esc(k)}">×</button>` : ""}</div>`;
};
function skillsBlock() {
  const m = mustSkills();
  // A resume's own list starts with nothing ticked (not the sample's Figma).
  if (m.own && JSON.stringify(S.skills) === DEFAULT_SKILLS) S.skills = {};
  const n = tickedCount(), full = n >= MAX_MUST;
  const intro = m.own ? `You have ${m.found} skill${m.found === 1 ? "" : "s"} in your resume. Select up to ${MAX_MUST} that a job must mention.` : `A job must mention every skill you check. Select up to ${MAX_MUST}.`;
  const adding = ui.addingSkill ? `<div class="panel" style="margin-top:8px;padding:12px"><label class="field-label t-body-14" for="fit-newskill" style="margin-top:0">New skill</label>
    <div class="row" style="gap:8px;margin-top:4px"><input id="fit-newskill" class="fieldbox grow" maxlength="${MAX_SKILL_LEN}" data-a="fitnewskill" data-input value="${esc(ui.newSkill || "")}" placeholder="For example Kotlin or Service design">${btn("Add", { a: "fitskilladd", cls: "primary sm" })}${btn("Cancel", { a: "fitskillcancel", cls: "ghost sm" })}</div>
    ${ui.skillErr ? `<p class="t-body-14" role="alert" style="margin-top:8px">${esc(ui.skillErr)}</p>` : ""}
    ${ownLines() ? `<div style="margin-top:8px">${check(ui.alsoResume, "Also add to my resume", "fitskillresume", "")}</div>` : ""}</div>` : btn("+ Add skill", { a: "addskill", cls: "ghost" });
  const consent = skillConsentPanel();
  return `<div class="row between t-body-14-m" style="margin-top:24px"><span>Must-have skills</span><span class="t-body-14 muted">${n} selected</span></div>
  <p class="t-body-14 muted" style="margin-top:4px">${intro}</p>${full ? `<p class="t-body-14" style="margin-top:4px" role="status">Untick one to choose another.</p>` : ""}
  <div style="margin-top:8px">${m.list.map((k) => skillRow(k, full)).join("")}</div>
  ${adding}${consent}
  ${real() && !m.own ? `<p class="t-body-14" style="margin-top:8px"><a class="link" href="#/profile/settings">Upload your resume to list your own skills</a></p>` : `<p class="t-body-14 muted" style="margin-top:8px">Skills come from your ${real() ? "resume and profile" : "resume"} and the ones you add.</p>`}`;
}
// Asks for resume storage when adding a skill to the resume met a 403 consent_required (Fit rules and Tailor).
const skillConsentPanel = () => (ui.skillConsent ? `<div class="panel" style="margin-top:8px;padding:12px" role="status"><p class="t-body-14">To add “${esc(ui.skillConsent)}” to your resume, SeekFolio needs to store your resume.</p><div style="margin-top:8px">${check(!!ui.resumeTick, RESUME_CONSENT, "resumetick", "")}</div><div class="row" style="gap:8px;margin-top:8px">${btn("Add to my resume", { a: "fitskillconsent", cls: "primary sm", dis: !ui.resumeTick })}${btn("Not now", { a: "fitskillnoconsent", cls: "ghost sm" })}</div></div>` : "");
// A resume stored before the PDF line-merge fix keeps the PDF's wrapped rows. On load they are joined once (repairLines) and
// saved back; the account already agreed to store its resume. Tailoring kept in this browser points at lines by index, so it
// is cleared for the old lines, and the page says so once.
const TIDIED = "We tidied your resume’s line breaks. Re-check any edits you made.";
function tidyStoredResume() {
  const old = S.onb.resumeLines; if (!Array.isArray(old) || !old.length) return;
  const lines = repairLines(old); if (lines.length === old.length && lines.every((l, i) => l === old[i])) return;
  S.onb.resumeLines = lines; sync.pushResume(S, true);
  const reset = (t) => ({ ...t, lineEdits: {}, edits: {}, status: {}, editing: null });
  S.tailor = reset(S.tailor);
  for (const k of Object.keys(S.stash || {})) if (S.stash[k]?.t) S.stash[k] = { ...S.stash[k], t: reset(S.stash[k].t) };
  ui.tidied = true; ui.note = TIDIED;
}
// Adds one skill to the stored resume's skills line (its own label and separator), or a last line "Skills: <skill>".
// The page's lines change only once the server has kept them. Used by Fit rules ("Also add to my resume") and Tailor
// ("Add to my original resume too"); ui.resumeAdded remembers which skills went in, for the Tailor row's note.
async function addSkillToResume(v) {
  const lines = [...ownLines()], sl = findSkillsLine(lines, tailorSkillsIn);
  if (sl) lines[sl.at] = sl.head + [...sl.items, v].join(sl.sep); else lines.push(`Skills: ${v}`);
  if (resumeGate()) { ui.skillConsent = v; render(); return; }
  const err = await sync.pushResume({ onb: { ...S.onb, resumeLines: lines } }, true);
  if (err?.status === 403) { ui.skillConsent = v; render(); return; }
  if (err) { toast(`Couldn’t add ${v} to your resume. Try again.`); return; }
  S.onb.resumeLines = lines; ui.skillConsent = null; ui.resumeAdded = { ...ui.resumeAdded, [v]: true }; toast(`Added ${v} to your resume.`);
}

const fitFields = () => {
  const sel = Object.values(S.titles).filter(Boolean).length;
  return `
  <div class="row between t-body-14-m"><span>Job titles</span><span class="t-body-14 muted">${sel} selected</span></div>
  <p class="t-body-14 muted" style="margin-top:4px">Show jobs with any of these titles. Select none to see all jobs.</p>
  <div class="chip-stack" style="margin-top:12px">
    ${D.TITLES.map((t) => `<button class="chip ${S.titles[t] ? "selected" : ""}" data-a="title" data-v="${esc(t)}">${S.titles[t] ? "✓" : "+"} ${esc(t)}</button>`).join("")}
    ${real() ? "" : `<button class="chip add" data-a="addtitle">+ Add title</button>`}</div>
  <div class="divider" style="margin-top:24px"></div>
  <label class="field-label t-body-14">Level</label>${select(D.LEVELS, S.level, "level", "Level")}
  <label class="field-label t-body-14">Experience</label>${select(D.EXPERIENCE, S.exp, "exp", "Experience")}
  <label class="field-label t-body-14">Location</label>${select(D.LOCATIONS, S.loc, "loc", "Location")}
  <label class="field-label t-body-14">Country</label>${countrySelect()}
  <label class="field-label t-body-14">State</label>${regionSelect()}
  <label class="field-label t-body-14">City</label>${citySelect()}
  <label class="field-label t-body-14">Salary floor</label>${select(D.SALARY, S.salary, "salary", "Salary floor")}
  <label class="field-label t-body-14">Work authorization</label>${select(D.AUTH, S.auth, "auth", "Work authorization")}
  ${S.auth !== D.AUTH[0] ? `<div style="margin-top:8px">${check(S.h1b, "Also show companies with past H-1B filings (public records)", "h1b", "")}</div>` : ""}
  ${skillsBlock()}
  <div class="divider" style="margin-top:24px;padding-top:16px"><button class="row between brand-text t-body-14-m" style="width:100%;min-height:44px" data-a="more"><span>More rules: deal-breakers</span><span>${S.more ? "⌃" : "⌄"}</span></button>
  <p class="t-body-14 muted">Deal-breakers hide postings entirely.</p>
  ${S.more ? `<div>${check(S.moreRules.onsite, "Hide on-site-only jobs", "moreRule", "onsite")}${check(S.moreRules.nosalary, "Hide jobs with no salary listed", "moreRule", "nosalary")}${check(S.moreRules.agency, "Hide staffing agencies", "moreRule", "agency")}</div>` : ""}</div>
  <div class="divider t-body-14 muted" style="margin-top:24px;padding-top:16px">Changes apply right away.</div>`;
};

const jobCard = (j) => {
  const st = jobStatus(j);
  return `<article class="panel jobcard" data-a="openjob" data-v="${j.id}">
  <div class="row" style="align-items:flex-start;gap:16px">
    <button class="opener grow" data-a="openjob" data-v="${j.id}" aria-label="Open ${esc(j.title)} at ${esc(j.company)}">${mono(j.mono, j.company)}<span class="grow"><span class="t-heading-16" style="display:block">${esc(j.title)}</span><span class="t-body-14 muted" style="display:block;margin-top:4px">${esc(j.company)}</span></span></button>
    <div class="row">${btn(st === "saved" ? "Saved ✓" : "Save", { a: "savejob", v: j.id })}${btn("Not interested", { a: "hidejob", v: j.id, cls: "ghost u" })}</div>
  </div>
  <p class="meta t-body-14">${esc(j.meta)}</p>
  <div class="foot">${(() => { const r = ruleInfo(j); return r.misses.length ? `<span class="t-body-14-m">${r.fit} of ${r.total} rules · <span class="bad">✕</span> ${esc(r.misses.join(" · "))}</span>` : `<span class="t-body-14-m ok">✓ All ${r.total} rules fit</span>`; })()}${match(j.match)}</div>${visaNote(j) ? `<p class="t-body-14 muted" style="margin-top:8px">${esc(visaNote(j))}</p>` : ""}
  <p class="way t-body-14">Your way in: <b>${esc(wayText(j))}</b></p></article>`;
};

function jobs() {
  const all = D.JOBS.filter((j) => jobStatus(j) !== "hidden");
  const newBase = jobsFor("New"), visaCut = newBase.filter(visaHidden);
  const newShown = S.showVisa ? newBase : newBase.filter((j) => !visaHidden(j));
  const cnt = { New: newShown.length, Saved: jobsFor("Saved").length, "In progress": jobsFor("In progress").length };
  let list = S.tab === "New" ? newShown : jobsFor(S.tab);
  const q = S.query.trim().toLowerCase(); if (q) list = list.filter((j) => (j.title + " " + j.company).toLowerCase().includes(q));
  if (S.filters["Work setup"]) list = list.filter((j) => j.meta.includes(S.filters["Work setup"] === "Remote" ? "Remote" : "Hybrid"));
  if (S.filters.Posted) list = list.filter((j) => (S.filters.Posted === "Today" ? j.meta.includes("Posted today") : !j.meta.includes("5 days")));
  if (S.sort === "Best match") list = [...list].sort((a, b) => (b.match[0] === "strong") - (a.match[0] === "strong"));
  const rules = 5 + (visaOn() ? 1 : 0);
  const rawNew = D.JOBS.filter((j) => jobStatus(j) === "new");
  const byTitle = rawNew.filter((j) => !titleOk(j)).length, bySalary = rawNew.filter((j) => titleOk(j) && salUpper(j) < salFloor()).length;
  const empty = S.tab === "New" ? (newShown.length === 0 && !q && !S.filters["Work setup"] && !S.filters.Posted ? `<div class="panel"><h3 class="t-heading-16">No jobs match your rules right now.</h3><p class="t-body-14 muted" style="margin-top:8px">${bySalary >= byTitle ? `Salary floor is hiding the most jobs (${bySalary}).` : `Job titles are hiding the most jobs (${byTitle}).`} Loosen a rule to see more.</p><div class="row" style="margin-top:16px">${btn(bySalary >= byTitle ? "Loosen salary floor" : "Select all titles", { a: bySalary >= byTitle ? "loosen" : "alltitles", cls: "primary" })}${btn("Edit fit rules", { a: "editrules" })}</div></div>` : `<div class="panel muted">No jobs match this search or filter.</div>`) : S.tab === "Saved" ? `<div class="panel"><h3 class="t-heading-16">Nothing saved yet</h3><p class="t-body-14 muted" style="margin-top:8px">Jobs you save show up here. Save a job to come back and apply later.</p><div style="margin-top:16px">${btn("Browse jobs", { a: "jobtab", v: "New", cls: "primary" })}</div></div>` : `<div class="panel muted">Jobs you open on a company site show up here until you mark them applied.</div>`;
  const fopts = { "Work setup": ["", "Remote", "Hybrid"], Posted: ["", "Today", "Past week"], Industry: [], "Company size": [] };
  return `<div class="wrap">
    <h1 class="t-heading-28">Jobs</h1>
    <p class="t-body-15 muted" style="margin-top:8px">${cnt.New} new matches since yesterday · <a class="link" href="#/today">${Object.values(S.prompts).filter(Boolean).length + S.opened.length} things need you in Today →</a></p>
    <div class="row" style="padding-top:24px;gap:16px"><div class="grow" style="position:relative"><input class="input" data-a="query" data-input placeholder="Search by role or company" value="${esc(S.query)}" aria-label="Search jobs"></div><div class="sort-w">${select(["Newest", "Best match"], S.sort, "sort", "Sort")}</div></div>
    <div class="row filters-row" style="padding-top:16px;gap:12px;position:relative"><span class="eyebrow">Filters</span>
      ${Object.keys(fopts).map((f) => `<span style="position:relative"><button class="chip filter-chip ${S.filters[f] ? "selected" : ""}" data-a="filter" data-v="${f}">${esc(f)}${S.filters[f] ? ": " + esc(S.filters[f]) : ""}<img src="assets/chevron.svg" width="16" height="16" style="transform:rotate(90deg);${S.filters[f] ? "filter:invert(1)" : ""}" alt=""></button>
        ${S.openFilter === f && fopts[f].length ? `<div class="panel" style="position:absolute;top:48px;left:0;z-index:5;padding:8px;min-width:160px">${fopts[f].map((o) => `<button class="btn ghost" style="width:100%;justify-content:flex-start" data-a="setfilter" data-v="${f}|${o}">${o || "Any"}</button>`).join("")}</div>` : ""}</span>`).join("")}
      <span class="t-body-14 muted">Quick filters only. Your saved rules are in Fit rules.</span></div>
    <div class="jobs-grid" style="margin-top:24px">
      <button class="btn rules-toggle" data-a="rulestoggle" aria-expanded="${!!ui.rulesOpen}">${ui.rulesOpen ? "Hide fit rules" : "Edit fit rules"} · ${rules} rules</button>
      <aside class="panel rules-panel ${ui.rulesOpen ? "open" : ""}"><div class="row between"><h2 class="t-heading-16">Your fit rules</h2><span class="eyebrow">${rules} rules</span></div><div style="margin-top:24px">${fitFields()}</div></aside>
      <section><div class="row between"><div class="segmented">${["New", "Saved", "In progress"].map((t) => `<button class="tab ${S.tab === t ? "active" : ""}" data-a="jobtab" data-v="${t}">${t} · ${cnt[t]}</button>`).join("")}</div><span class="t-body-14 muted">From 3 job boards · updated 6:00 AM</span></div>
        <p class="t-body-14 muted" style="padding-top:12px">${S.tab === "New" && visaOn() ? `New · ${newShown.length} of ${newBase.length} · ` : ""}${all.length} jobs match your titles and must-have skills</p>
        ${S.tab === "New" && visaOn() && (visaCut.length || S.showVisa) ? `<div class="banner" style="margin-top:0;margin-bottom:12px"><span class="t-body-14 grow">${S.showVisa ? "Showing jobs your visa rule would hide." : `${visaCut.length} more job${visaCut.length === 1 ? " is" : "s are"} hidden by your visa rule: ${[["no", "says no sponsorship"], ["unknown", "doesn’t say"], ["past", "has past filings only"]].map(([k, l]) => [visaCut.filter((j) => j.sponsor === k).length, l]).filter(([n]) => n).map(([n, l]) => `${n} ${l}`).join(", ")}.`}</span>${btn(S.showVisa ? "Hide them" : "Show them", { a: "showvisa" })}</div>` : ""}
        <div class="stack" style="margin-top:16px">${list.map(jobCard).join("") || empty}</div>
        <p class="t-body-14 muted" style="padding-top:24px">Fictional jobs · Prototype. Saves and application records stay in this browser only.</p></section>
    </div></div>`;
}

const postingHtml = (co, src = D.POSTING) => src.map((s) => `<h3 class="t-heading-16">${esc(s.h)}</h3>` + s.p.map((p) => `<p class="t-body-15">${Array.isArray(p) ? p.map((x) => (Array.isArray(x) ? ev(x[0], x[1]) : esc(x.replace("Haven", co)))).join("") : esc(p.replace("Haven", co))}</p>`).join("")).join("");

function jobDetail(id) {
  const j = jobById(id) || jobById("northstar"); S.current = j.id; useJob(j.id);
  const co = j.company, t0 = tailorInfo(), st = jobStatus(j);
  const mine = !S.tailor.job || S.tailor.job === j.id, t = mine ? t0 : { ...t0, state: "none" };
  const fit = j.id === "northstar" ? D.FIT_NS : D.FIT, post = D.DETAIL[j.id] || D.POSTING;
  const pp = D.PEOPLE[j.id], added = S.addedPeople[j.id] || [];
  const know = knowsAt(j), team = pp ? pp.team : [];
  const nPeople = know.length + team.length + added.length;
  const isApplied = S.apps.some((a) => a.id === j.id + "-app");
  const asking = !isApplied && (S.opened.some((o) => o.id === j.id) || (j.id === "northstar" && S.prompts.northstar));
  const bars = (items) => `<div class="bars">${items.map(([, k]) => `<span class="bar ${k}"></span>`).join("")}</div>`;
  const first = co.split(" ")[0];
  const resumeBar = needsResume() ? resumePrompt("primary full") : t.state === "done"
    ? `<p class="t-body-14"><b>Your tailored resume for this job is ready.</b> Apply on the company site when you are.</p>
      <div class="eyebrow" style="margin-top:12px">Apply with</div>
      ${[["tailored", `Tailored for ${first}`, `${t.ch.length} changes${real() ? "" : " · Dec 2"}`], ["original", "Original", real() ? "Your resume" : "Ritika_Jossan_Resume.docx · Nov 20"]].map(([k, a, b]) => `<button class="radio-row" role="radio" aria-checked="${S.applyWith === k}" data-a="applywith" data-v="${k}"><span class="radio ${S.applyWith === k ? "on" : ""}"></span><span class="t-body-14"><b>${a}</b> <span class="muted">· ${b}</span></span></button>`).join("")}
      <div class="foot-actions">${btn("Apply on company site", { a: "apply", cls: "primary full" })}${btn("View", { a: "viewresume", cls: "sm" })}${btn("Word", { a: "dlresume", cls: "sm" })}${btn("PDF", { a: "pdfresume", cls: "sm" })}${btn("Edit resume", { a: "nav", v: "tailor", cls: "sm span" })}${btn("Create cover letter", { a: "nav", v: "cover", cls: "sm span2" })}</div>`
    : `<p class="t-body-14">Your resume: <b>Original</b>${real() ? "" : " · Ritika_Jossan_Resume.docx · Nov 20"}</p><div class="foot-actions pair">${btn(t.state === "part" ? "Continue tailoring" : "Tailor resume", { a: "nav", v: "tailor", cls: "primary" })}${btn("Create cover letter", { a: "nav", v: "cover" })}</div>`;
  const banners = `
    ${j.closed && !S.closedDismissed[j.id] ? `<div class="banner warn"><span class="t-body-14-m grow">This posting may be closed.</span>${btn("Open company site ↗", { a: "toast", v: "Opens the company site in a new tab (simulated)." })}${btn("Hide job", { a: "hidejob", v: j.id, cls: "ghost u" })}<button class="btn ghost sm" data-a="closedx" data-v="${j.id}" aria-label="Dismiss">✕</button></div>` : ""}
    ${asking ? `<div class="banner"><div class="grow"><div class="t-body-14-m">Did you apply to ${esc(co)}?</div><div class="t-body-14 muted">You opened the company site 4 minutes ago.</div></div>${btn("Yes, mark applied", { a: "markapplied", v: j.id, cls: "primary" })}${btn("Not yet", { a: "dismiss", v: j.id })}${btn("Not interested", { a: "dismiss", v: j.id, cls: "ghost u" })}</div><p class="t-body-14 muted" style="margin-top:8px">Skip it and this waits in Today. Nothing is marked without your answer.</p>` : ""}`;
  const strip = `<div class="strip row" style="gap:16px"><span class="eyebrow">Your way in</span>${know.length + team.length ? `<span class="row" style="gap:0">${[...know, ...team].slice(0, 3).map(ava).join("")}</span>` : ""}<span class="grow t-body-14">${esc(wayText(j)[0].toUpperCase() + wayText(j).slice(1))}${j.people || j.id === "haven" ? "" : " at " + esc(co)}</span>${btn("Reach out" + (nPeople ? " · " + nPeople : ""), { a: "people", id: j.id })}</div>`;
  const fitLine = j.miss ? `${j.rules.replace(" rules", "")} rules fit · <span class='bad'>✕</span> ${esc(j.miss)}` : esc(j.rules);
  return `<div class="wrap">
    <div class="row between"><a class="back t-body-14" href="#/jobs">← Back</a><span class="eyebrow">${real() ? "" : "Found Dec 1 · "}${esc("Posted " + j.meta.split("Posted ")[1])}</span></div>
    <div class="two job-two" style="margin-top:8px">
      <article class="panel posting">
        <div class="row" style="gap:16px">${mono(j.mono, j.company)}<h1 class="t-heading-20 grow">${esc(j.title)}</h1>${btn(st === "saved" ? "🔖 Saved" : "Save", { a: "savejob", v: j.id })}${btn("Apply on company site ↗", { a: "apply" })}</div>
        <p class="t-body-14 muted" style="margin-top:16px">${esc(co)} · ${esc(j.meta.replace(/ · Posted.*/, ""))} · ${esc(j.meta.split("· ").pop())}</p>
        ${banners}${strip}
        <p class="eyebrow" style="margin-top:16px">Highlighted: ✓ 7 you match · ~ 2 in other words · ⊘ 3 missing</p>
        <div class="divider" style="margin:16px -24px 0"></div>
        <p class="eyebrow" style="margin-top:16px">${esc(co)} / Product &amp; design</p>${postingHtml(co, post)}</article>
      <aside class="panel side-fit">
        <div class="side-scroll skill-groups">
          <h2 class="t-heading-20">Does this job fit you?</h2>
          <button class="coll t-body-14" data-a="fitopen"><span class="ok">${fitLine}</span><span>${ui.fitOpen ? "⌃" : "⌄"}</span></button>
          ${ui.fitOpen ? `<ul class="t-body-14 muted" style="margin:0 0 8px;padding-left:20px"><li>Level: ${esc(S.level)}</li><li>Experience: ${esc(S.exp)}</li><li>Location: ${esc(S.loc)}</li><li>Salary floor: ${esc(S.salary)}</li><li>Must-have skills: ${Object.keys(S.skills).filter((k) => S.skills[k]).join(", ") || "none"}</li>${j.miss ? `<li class="bad">${esc(j.miss)}</li>` : ""}</ul>` : ""}
          <div class="divider" style="margin-top:8px"></div>
          <h2 class="t-heading-20" style="margin-top:24px">Skills match: ${fit.total || "9 of 12"}</h2><p class="t-body-14 muted" style="margin-top:4px">Counted from the skills this posting names, compared with your resume. Required skills matter most.</p>
          ${fit.groups.map(([g, n, items]) => `<div style="margin-top:16px"><div class="meter t-body-14"><span>${g}</span><span class="t-body-14-m">${n}</span></div>${bars(items)}</div>`).join("")}
          <p class="eyebrow" style="margin-top:24px;text-transform:none;letter-spacing:.2px">Filled = strong · Outlined = partial · Empty = missing. Confirmed ≠ mentioned in your resume.</p>
          ${[["Strong", "s"], ["In other words", "r"], ["Missing from resume", "m"]].map(([lab, k]) => `<div class="grp"><span class="eyebrow">${lab}</span><div class="items">${fit.groups.flatMap(([g, , items]) => items.filter((i) => i[1] === k).map((i) => `<span class="tile">${D.MK[k]} ${esc(i[0])}${k === "m" ? `<span class="req">${g.startsWith("Preferred") ? "Preferred" : "Required"}</span>` : ""}</span>`)).join("")}</div></div>`).join("")}
          <p class="t-body-14 muted" style="margin-top:24px">Based on this fictional posting and your resume. Your answers stay in this browser. You apply on the company site.</p>
        </div>
        <div class="side-foot"><button class="coll t-body-14" data-a="readsopen"><span>Reads cleanly · 6 of 6 checks</span><span>${ui.readsOpen ? "⌃" : "⌄"}</span></button>${ui.readsOpen ? `<p class="t-body-14 muted" style="margin:0 0 8px">Plain headings, standard dates, no tables or images. Your file parses as text.</p>` : ""}${resumeBar}</div>
      </aside></div></div>`;
}

function applyModal() {
  const t = tailorInfo();
  return `<div class="scrim" data-a="closemodal"><div class="modal" role="dialog" aria-modal="true" aria-label="Apply with your original resume?" data-stop>
    <div class="row between" style="align-items:flex-start"><h2 class="t-heading-28">Apply with your original resume?</h2><button class="btn ghost sm" data-a="closemodal" aria-label="Close">✕</button></div>
    <p class="t-body-15 muted" style="margin-top:16px">Employers often search resumes for the exact words in the posting. Right now your resume says some of them differently.</p>
    <div class="row statbox" style="gap:48px;margin-top:24px"><div><div class="eyebrow">Required skills, as is</div><div class="t-heading-20">6 of 9</div></div><div><div class="eyebrow">After tailoring</div><div class="t-heading-20">8 of 9</div></div></div>
    <p class="t-body-14 muted" style="margin-top:24px">Example: “component library” becomes “design systems”, because the posting says so.</p>
    <p class="t-body-14 muted" style="margin-top:16px">No one can promise a shortlist, but matching the posting’s words helps your resume get found. You approve every change, and nothing untrue is added.</p>
    <div class="row wrap-row" style="margin-top:24px">${btn("Tailor resume", { a: "modaltailor", cls: "primary" })}${btn("Apply anyway ↗", { a: "applyanyway" })}<span class="grow"></span>${btn("Don’t show this again", { a: "noask", cls: "ghost u" })}</div></div></div>`;
}

function tailor() {
  useJob(S.current); S.tailor.job = S.current;
  if (needsResume()) return `<div class="wrap"><a class="back t-body-14" href="#/${jobPath(S.current)}">← Back to job</a><section class="panel" style="margin-top:24px">${resumePrompt("primary")}</section></div>`;
  keywords.load(currentJob(), ownLines());
  const t = tailorInfo(), j = currentJob(), k = kit();
  const lines = resumeText();
  // Skills confirmed here and then added to the stored resume are in it now, so they left k.ask; their row stays with a note.
  const addedRows = ownLines() ? Object.keys(ui.resumeAdded || {}).filter((s) => S.tailor.skills[s] === "have" && !k.ask.some(([x]) => x === s)) : [];
  const chips = (list) => `<ul class="chip-stack" style="list-style:none;padding:0;margin-top:8px">${list.map((x) => `<li class="skill">${esc(x.phrase)}</li>`).join("")}</ul>`;
  const kwBlock = k.kw ? `<section class="panel"><h2 class="t-heading-20">Keywords from this posting</h2><p class="t-body-14" style="margin-top:8px">${esc(keywordCountLine(k.kw))}</p>
          ${k.kw.found.length ? `<h3 class="t-body-14-m" style="margin-top:16px">In your resume (${k.kw.found.length})</h3>${chips(k.kw.found)}` : ""}
          ${k.kw.missing.length ? `<h3 class="t-body-14-m" style="margin-top:16px">Not in your resume (${k.kw.missing.length})</h3>${chips(k.kw.missing)}` : ""}</section>` : "";
  const changeCard = (c, i) => {
    const s = chStatus(c), before = baseLines()[c.line];
    const body = S.tailor.editing === c.id
      ? `<textarea data-a="editdraft" data-input data-id="${c.id}" rows="2" aria-label="Edit this line">${esc(S.tailor.edits[c.id] ?? c.after)}</textarea><div class="chg-actions">${btn("Save edit", { a: "saveedit", id: c.id, cls: "primary" })}${btn("Cancel", { a: "canceledit", cls: "ghost" })}</div>`
      : `<p class="before t-body-14 ${s === "accepted" ? "struck" : ""}" style="margin-top:12px">${esc(before)}</p><p class="t-body-15" style="margin-top:8px">${esc(s === "edited" ? S.tailor.edits[c.id] : c.after)}</p><p class="t-body-14 muted" style="margin-top:8px">${esc(c.note)}</p>
        <div class="chg-actions">${btn("Accept", { a: "accept", id: c.id, cls: s === "accepted" ? "primary" : "" })}${btn("Reject", { a: "reject", id: c.id, cls: s === "rejected" ? "primary" : "" })}${btn("Edit", { a: "startedit", id: c.id })}${btn("Ask AI to edit", { a: "askai", id: c.id })}${s !== "waiting" ? btn("Undo", { a: "undochg", id: c.id, cls: "ghost u" }) : ""}</div>`;
    return `<article class="panel chg ${s === "waiting" ? "dashed" : ""}"><div class="row between"><span class="eyebrow">Change ${String(i + 1).padStart(2, "0")} · ${esc(c.skill)}</span><span class="badge ${s === "edited" ? "accepted" : s}">${s}</span></div>${body}</article>`;
  };
  return `<div class="wrap">
    <div class="row between"><a class="back t-body-14" href="#/${jobPath(S.current)}">← Back to job</a><span class="eyebrow">${esc(j.company)} / ${esc(j.title)}</span></div>
    <p class="eyebrow brand" style="margin-top:16px">Tailor resume / You approve</p>
    <h1 class="t-heading-28" style="margin-top:8px">A stronger resume. Still your experience.</h1>
    <p class="t-body-15 muted" style="margin-top:8px">${t.ch.length} suggested change${t.ch.length === 1 ? "" : "s"} · ${t.pendingSkills} skill${t.pendingSkills === 1 ? "" : "s"} to confirm. ${k.live ? `The posting names ${k.named.length} skill${k.named.length === 1 ? "" : "s"} SeekFolio checks for; your resume shows ${k.shown}.` : `Required skills <b style="color:var(--text-primary)">6 of 9 → ${t.req} of 9</b> as you approve changes.`}</p>
    <div class="two" style="margin-top:24px">
      <div>
        ${kwBlock}
        ${k.ask.length || addedRows.length ? `<section class="panel"><h2 class="t-heading-20">Not in your resume. Which of these are true?</h2><p class="t-body-14 muted" style="margin-top:8px">Nothing is added until you approve the change. These questions are optional and never block download.</p>
          ${[...k.ask, ...addedRows.map((s) => [s, ""])].map(([s, kind], i) => { const a = S.tailor.skills[s], done = !kind; return `<div class="row between" style="padding:${i ? "2px" : "0"} 0;${i ? "border-top:1px solid var(--border-default);" : ""}margin-top:${i ? "2px" : "16px"}"><span class="t-body-15">${esc(s)} <span class="t-body-14 muted">${kind}</span></span>${done ? `<span class="t-body-14" role="status">✓ Added to your resume</span>` : a ? `<span class="t-body-14">${a === "have" ? "✓ You have this" : "Not added"} · <button class="link" data-a="undoskill" data-v="${esc(s)}">Undo</button>${a === "have" && ownLines() ? ` · ${btn("Add to my original resume too", { a: "skillresume", v: s, cls: "sm" })}` : ""}</span>` : `<span class="row" style="gap:8px">${btn("I have this", { a: "skillhave", v: s, cls: "sm" })}${btn("I don’t", { a: "skillno", v: s, cls: "sm" })}</span>`}</div>`; }).join("")}${S.tailor.skills[ui.skillConsent] ? skillConsentPanel() : ""}</section>` : ""}
        ${t.ch.length ? "" : `<section class="panel"><p class="t-body-14">${esc(emptyNote(k))}</p></section>`}
        <p class="t-body-14-m" style="margin:24px 0 16px">${t.done} of ${t.ch.length} reviewed</p>
        <div class="stack" style="margin:0">${t.ch.map(changeCard).join("")}</div>
      </div>
      <div class="stack" style="margin:0">
        <section class="panel"><div class="row between"><h2 class="t-heading-20">Resume preview</h2>${check(S.tailor.hl, "Highlight changes", "hlchanges", "").replace('class="check-row"', 'class="check-row" style="width:auto"')}</div>
          <p class="t-body-14 muted" style="margin-top:8px">Click any line to edit it yourself. Dashed lines are waiting. Highlighted lines are accepted or edited.</p>
          ${ui.tidied ? `<p class="t-body-14" role="status" style="margin-top:8px">${esc(TIDIED)}</p>` : ""}
          <div class="resume-paper" style="margin-top:16px">${ownLines() ? "" : `<h4 class="r-name">Ritika Jossan</h4>`}${resumeMarkup(lines, { name: !!ownLines(), attrs: (i) => { const c = changeAt(t.ch, i); const waiting = c && chStatus(c) === "waiting"; const hl = S.tailor.hl && (S.tailor.lineEdits[i] != null || (c && ["accepted", "edited"].includes(chStatus(c)))); return { cls: `${waiting ? "waiting" : ""} ${hl ? "hl" : ""}`.trim(), attrs: `contenteditable="true" spellcheck="false" data-a="lineedit" data-input` }; } })}</div>
          <p class="t-body-14 muted" style="margin-top:12px">Layout is SeekFolio’s; your words are unchanged.</p></section>
        <section class="panel row" style="gap:16px">${btn("Download PDF", { a: "pdfresume", cls: t.state === "done" ? "primary" : "", dis: t.state !== "done" })}${btn("Download Word", { a: "dlresume", dis: t.state !== "done" })}<span class="t-body-14 muted">${t.state === "done" ? "Every change is decided. Your tailored resume is saved for this job." : `${t.left} change${t.left === 1 ? "" : "s"} left to review. Download unlocks when each one is accepted, edited or rejected.`}</span></section>
      </div></div></div>`;
}

function coverText() {
  const c = S.cover, w = c.tone === "Warm";
  const sent = { "Accessibility (WCAG)": "collaborated with engineers on accessible product interfaces", "Design systems": "maintained a shared component library for product teams", Prototyping: "prototyped in Figma to explore product ideas" };
  const picks = Object.keys(sent).filter((k) => c.hl[k]).map((k) => sent[k]);
  const jb = currentJob(), co = jb.company;
  const base = {
    hi: w ? "Hi Hiring team," : "Dear Hiring team,",
    intro: w ? `I’m excited to apply for the ${jb.title} role at ${co}. ${co}’s ${jb.blurb || "work"} is the kind of work I want to do next.` : `I am writing to apply for the ${jb.title} role at ${co}. ${co}’s ${jb.blurb || "work"} is work I would like to do next.`,
    body: `With five years as a product designer, I have ${picks.length ? picks.join(". I have ") : "worked on complex product workflows"}.` + (c.length === "Standard" ? " I am comfortable working with product and engineering and communicating design decisions." : ""),
    links: real() ? (S.links[0] ? `You can see my work at ${S.links[0].url}.` : "") : "You can see my work at ritikajossan.design.",
    close: `Thank you for reading. I’d love to talk about how I can help.  ${w ? "Warmly" : "Sincerely"}${real() ? "" : ", Ritika Jossan"}`,
  };
  return Object.fromEntries(Object.entries(base).map(([k, v]) => [k, c.edits[k] ?? v]));
}

function cover() {
  useJob(S.current); S.tailor.job = S.current;
  const c = S.cover, tx = coverText(), j = currentJob(), ok = c.approved;
  const left = kit().ask.map(([s]) => s).filter((s) => S.tailor.skills[s] !== "have");
  const P = (k, src) => `<p class="t-body-15" contenteditable="true" spellcheck="false" data-a="coveredit" data-k="${k}" data-input>${esc(tx[k])}</p>${src ? `<p class="eyebrow src">${src}</p>` : ""}`;
  const seg = (name, opts) => `<div class="row" style="gap:8px;margin-top:8px">${opts.map((o) => `<button class="chip ${c[name] === o ? "selected" : ""}" style="height:40px;min-height:40px" data-a="cover" data-v="${name}|${o}">${o}</button>`).join("")}</div>`;
  return `<div class="wrap"><a class="back t-body-14" href="#/${jobPath(S.current)}">← Back to job</a>
    <h1 class="t-heading-28" style="margin-top:16px">Cover letter</h1><p class="t-body-15 muted" style="margin-top:4px">${esc(j.title)} · ${esc(j.company)} · Optional</p>
    ${real() ? `<p class="t-body-14 banner" role="note">This letter starts from a fixed template, not from your resume. Edit each paragraph so it is true for you.</p>` : ""}
    <div class="cover-grid">
      <section class="panel letter dashed"><p class="eyebrow">AI draft · You approve · Click any paragraph to edit</p><p class="t-body-14 muted" style="margin-top:16px">${real() ? esc(meMail()) : "Ritika Jossan · Seattle · ritika.jossan@example.com · ritikajossan.design"}</p>
        <div style="margin-top:24px">${P("hi")}${P("intro")}${P("body", j.live ? "From: your resume" : "From: the job posting")}${P("links", "From: your work links")}${P("close")}</div></section>
      <aside class="stack" style="margin:0"><section class="panel"><div class="eyebrow">Addressed to</div><div style="margin-top:8px"><span class="chip selected" style="height:40px;min-height:40px">Hiring team</span></div>
        <div class="eyebrow" style="margin-top:24px">Length</div>${seg("length", ["Short", "Standard"])}
        <div class="eyebrow" style="margin-top:24px">Tone</div>${seg("tone", ["Warm", "Formal"])}
        <div class="eyebrow" style="margin-top:24px">Highlight</div><div class="row wrap-row" style="margin-top:8px">${Object.keys(c.hl).map((k) => `<button class="chip ${c.hl[k] ? "selected" : ""}" style="height:40px;min-height:40px" data-a="coverhl" data-v="${esc(k)}">${c.hl[k] ? "✓" : "+"} ${esc(k)}</button>`).join("")}</div></section>
        <section class="panel"><h2 class="t-heading-16">Only true things go in</h2><p class="t-body-14 muted" style="margin-top:8px">Only your resume, the posting and skills you confirmed. No made-up numbers or referrals.</p>${left.length ? `<p class="t-body-14" style="margin-top:12px">Left out: ${esc(left.join(", "))}. You haven’t confirmed ${left.length === 1 ? "it" : "them"}.</p>` : ""}</section>
        <section class="panel"><div class="row">${btn(ok ? "Approved ✓" : "Approve letter", { a: "approveletter", cls: "primary" })}${real() ? "" : btn("Ask AI to edit", { a: "askai" })}</div>
          <div class="divider" style="margin-top:16px"></div><div class="row wrap-row" style="margin-top:16px">${btn("Copy text", { a: "copyletter", dis: !ok })}${btn("Download PDF", { a: "pdfletter", dis: !ok })}${btn("Download Word", { a: "dlletter", dis: !ok })}</div>
          <p class="t-body-14 muted" style="margin-top:16px">Copy and download unlock after you approve. Saved for this job only.</p></section></aside></div></div>`;
}

const ICON = { Waiting: "◷", Replied: "✉", Interview: "✉", Rejected: "✕", "No reply": "○" };
function applied() {
  if (real()) for (const a of S.apps) if (a.appliedAt) a.day = daysSince(a.appliedAt);
  const need = S.apps.filter((a) => a.status === "Waiting" && a.day >= 6).length;
  return `<div class="wrap"><h1 class="t-heading-28">Applied</h1><p class="t-body-15 muted" style="margin-top:8px">${S.apps.length} applications · ${need} need a follow-up.</p>
    <div style="margin-top:24px">${real() && !S.apps.length ? `<p class="t-body-14 muted">No applications yet. Open a job and mark it applied to track it here.</p>` : D.STATUSES.map((s) => { const l = S.apps.filter((a) => a.status === s); return `<section class="group"><div class="row" style="gap:12px"><span class="spill ${s === "Interview" ? "good" : ""}"><span class="ico">${ICON[s]}</span>${s}</span><span class="eyebrow">${l.length} application${l.length === 1 ? "" : "s"}</span></div>${l.length ? l.map((a) => `<button class="panel app-row" data-a="openapp" data-v="${a.id}"><div class="top">${mono(a.mono, a.company, logoOf(a.id))}<div class="grow"><div class="t-heading-16">${esc(a.title)}</div><div class="t-body-14 muted">${esc(a.company)}</div></div><span class="eyebrow ${a.status === "Waiting" && a.day >= 6 ? "warn" : ""}">Day ${a.day}</span><span class="spill ${a.status === "Interview" ? "good" : ""}"><span class="ico">${ICON[a.status]}</span>${a.status}</span><span class="muted">›</span></div><div class="t-body-14 muted" style="margin-top:8px">Resume used · ${esc(a.resume)} · ${esc(a.company)}</div></button>`).join("") : `<p class="t-body-14 muted" style="margin-top:12px">No applications here yet.</p>`}</section>`; }).join("")}</div>
    <p class="t-body-14 muted" style="margin-top:32px">${real() ? "Applications, their status and timeline are saved to your account. Resume versions stay in this browser." : "Resume versions, messages, and status changes are stored in this browser only."}</p></div>`;
}

function appDetail(id) {
  const a = S.apps.find((x) => x.id === id); if (!a) return applied();
  if (real() && a.appliedAt) a.day = daysSince(a.appliedAt);
  const msgs = [...a.messages, ...S.messages.filter((m) => m.job + "-app" === a.id).map((m) => [m.when, m.to, m.text])];
  const nudge = a.status === "Waiting" && a.day >= 6 && !S.snoozed[a.id];
  return `<div class="wrap"><a class="back t-body-14" href="#/applied">← Back to Applied</a>
    <section class="panel row" style="gap:16px">${mono(a.mono, a.company, logoOf(a.id))}<div class="grow"><h1 class="t-heading-28">${esc(a.title)}</h1><p class="t-body-14 muted">${esc(a.company)}</p></div><div class="status-w"><div class="t-body-14 muted" style="margin-bottom:4px">Change status</div>${select(D.STATUSES, a.status, "appstatus", "Change status")}${real() ? `<div style="margin-top:8px">${btn("Remove from Applied", { a: "appdelask", id: a.id, cls: "ghost u sm" })}</div>` : ""}</div></section>
    ${nudge ? `<section class="panel warn" style="margin-top:16px"><p class="eyebrow warn">Day ${a.day}</p><p class="t-body-15" style="margin-top:8px">No reply yet. This is a good time to follow up.</p><div class="row" style="margin-top:16px">${btn("Follow up →", { a: "followup", id: a.id, cls: "primary" })}${btn("Snooze 3 days", { a: "snooze", id: a.id })}${btn("Let it go", { a: "letgo", id: a.id, cls: "ghost" })}</div></section>` : ""}
    <div class="appdet-grid">
      <section class="panel"><h2 class="t-heading-20">Timeline</h2>${a.timeline.map(([d, t]) => `<div class="row" style="padding:12px 0;border-top:1px solid var(--border-default);margin-top:12px;gap:24px"><span class="eyebrow" style="width:56px">${esc(shortDate(d))}</span><span class="t-body-14">${esc(t)}</span></div>`).join("")}</section>
      <div class="stack" style="margin:0"><section class="panel"><h2 class="t-heading-20">Resume sent: ${esc(a.resume)}</h2><p class="t-body-14 muted" style="margin-top:8px">Original · ${esc(a.company)}</p><div style="margin-top:16px">${btn("Open saved version →", { a: "dlresume" })}</div></section>
        <section class="panel"><h2 class="t-heading-20">Messages sent</h2>${msgs.length ? msgs.map(([d, to, tx]) => `<div style="margin-top:16px;padding-top:16px;border-top:1px solid var(--border-default)"><div class="eyebrow">${esc(shortDate(d))}</div><div class="t-body-14-s" style="margin-top:8px">${esc(to)}</div><p class="t-body-14 muted" style="margin-top:8px">${esc(tx)}</p></div>`).join("") : `<p class="t-body-14 muted" style="margin-top:12px">${real() ? "No messages yet." : "Nothing sent yet."}</p>`}</section></div></div></div>`;
}

function followupModal() {
  const a = S.apps.find((x) => x.id === ui.modal.id);
  return `<div class="scrim" data-a="closemodal"><div class="modal" role="dialog" aria-modal="true" aria-label="Draft follow-up" data-stop>
    <h2 class="t-heading-20">Follow up with ${esc(a.company)}</h2><p class="t-body-14 muted" style="margin-top:8px">${real() ? CANT_SEND : "A draft in your words. Nothing is sent until you click Send, and SeekFolio never reads replies."}</p>
    <textarea data-a="fudraft" data-input rows="6" style="width:100%;margin-top:16px;font:400 15px/22.5px var(--font-sans);padding:12px;border:1px solid var(--border-default);border-radius:6px">${esc(ui.modal.text)}</textarea>
    <div class="row" style="margin-top:16px">${real() ? `${btn("Copy text", { a: "fucopy", cls: "primary" })}${btn("I sent it", { a: "fusent" })}` : `${btn("Send from my Gmail", { a: "fusend", cls: "primary" })}${btn("Copy text", { a: "fucopy" })}`}${btn("Cancel", { a: "closemodal", cls: "ghost" })}</div></div></div>`;
}

/* ---------------- "How job fit rules work" ---------------- */
// Shown once per browser on the first visit to Fit rules (S.fitTourSeen, kept with the rest of this browser's state),
// then from the link next to the heading. Next, Back and Done move through it; Escape closes it.
const TOUR = [
  ["Job titles decide what you see", "Job titles decide which postings you see. Pick the titles you want, or none to see every posting."],
  ["Each rule marks a posting", "Each rule (level, experience, location, salary floor, must-have skills and work authorisation) marks a posting ✓ fits, ✗ doesn’t, or ? not stated. The Jobs list sorts by how many fit when you choose “Most rules fit”."],
  ["Must-have skills", "A posting must mention every skill you tick, so tick up to 5 that matter most. You can add your own skills too."],
  ["Deal-breakers", "Deal-breakers, under More rules, hide postings entirely."],
  ["Nothing showing?", "If no postings show, use Widen filters on the Jobs page. Each button relaxes one filter, and Undo puts it back."],
];
function tourPanel() {
  const i = ui.tour, [h, p] = TOUR[i], last = i === TOUR.length - 1;
  return `<section class="panel tour" role="dialog" aria-modal="false" aria-labelledby="tour-h" aria-describedby="tour-p" style="margin-bottom:16px;max-width:608px" data-tour>
    <div class="row between"><span class="eyebrow">How job fit rules work · Step ${i + 1} of ${TOUR.length}</span><button class="btn ghost sm" data-a="tourclose" aria-label="Close how fit rules work">×</button></div>
    <h3 class="t-heading-16" id="tour-h" tabindex="-1" style="margin-top:8px">${esc(h)}</h3><p class="t-body-14" id="tour-p" style="margin-top:8px">${esc(p)}</p>
    <div class="row" style="gap:8px;margin-top:16px">${btn("Back", { a: "tourback", cls: "sm", dis: i === 0 })}${last ? btn("Done", { a: "tourclose", cls: "primary sm" }) : btn("Next", { a: "tournext", cls: "primary sm" })}</div></section>`;
}
const tourFocus = () => document.getElementById("tour-h")?.focus();
const tourClose = () => { ui.tour = null; render(); document.querySelector('[data-a="touropen"]')?.focus(); };

function profile(tab) {
  if (tab === "links") tab = "resume";
  S.profileTab = tab;
  const firstTour = tab === "fit" && !S.fitTourSeen;
  if (firstTour) { S.fitTourSeen = true; ui.tour = 0; setTimeout(tourFocus, 0); }
  const tabs = [["fit", "Fit rules"], ["resume", "Resume and links"], ["accounts", "Connected accounts"], ["settings", "Settings"]];
  const cur = tabs.find((t) => t[0] === tab) || tabs[0];
  const row = (i, inner) => `<div class="row between" style="padding:16px 0;${i ? "border-top:1px solid var(--border-default);" : ""}align-items:flex-start;gap:24px">${inner}</div>`;
  const t = tailorInfo(), nsApplied = S.apps.some((a) => a.id === "northstar-app");
  const vers = real() ? [] : [["northstar", "Northstar Studio", nsApplied ? "Sent · applied Dec 4" : "Not applied yet", t.state === "done" ? `${t.ch.length} changes · Dec 2` : "in progress"], ["lumen", "Lumen Health", "Sent · applied Nov 27", "2 changes · Nov 27"], ["fernway", "Fernway", "Sent · applied Nov 24", "4 changes · Nov 24"]].filter((v) => !S.versionsDeleted[v[0]]);
  const hunterLeft = (real() ? 25 : 18) - Object.keys(S.lookups).filter((k) => k !== "northstar").length;
  const body = {
    fit: `${ui.tour != null ? tourPanel() : ""}<p class="t-body-14 muted">The same settings as the rules on Jobs: titles, level, experience, location, salary, authorization, and skills.</p><div class="panel" style="margin-top:16px;max-width:608px">${fitFields()}</div>`,
    resume: `<div class="eyebrow">Original</div>${real() ? `<div class="panel" style="margin-top:8px"><p class="${ownLines() ? "t-body-15-m" : "t-body-14 muted"}">${ownLines() ? `${esc(S.onb.file)} · ${ownLines().length} ${ownLines().length === 1 ? "line" : "lines"}` : "No resume yet. Add one in Settings."}</p><div style="margin-top:12px">${btn(ownLines() ? "Manage in Settings" : "Go to Settings", { a: "nav", v: "profile/settings" })}</div></div>` : `<div class="panel row" style="margin-top:8px;gap:16px"><div class="grow"><div class="t-heading-16">Ritika_Jossan_Resume.docx</div><div class="t-body-14 muted">1 page · Updated Nov 20 · Your original. Tailoring never changes it.</div></div>${btn("Open PDF", { a: "pdfresume" })}${btn("Word", { a: "dlresume" })}${btn("Replace file", { a: "toast", v: "The sample account’s resume can’t be replaced. Sign in to use your own." })}</div>`}
      <div class="eyebrow" style="margin-top:32px">Tailored versions · ${vers.length}</div>
      <div class="panel" style="margin-top:8px;padding-top:0;padding-bottom:0">${vers.length ? vers.map(([id, co, st, n], i) => row(i, `<div class="grow"><div class="row" style="gap:12px"><span class="t-heading-16">${co}</span><span class="badge ${st.startsWith("Not") ? "waiting" : ""}">${st}</span></div><div class="t-body-14 muted" style="margin-top:4px">${n}</div></div><div class="row">${btn("Open", { a: "openver", v: id })}${btn("Delete", { a: "delver", v: id, cls: "ghost u" })}</div>`)).join("") : `<p class="t-body-14 muted" style="padding:16px 0">No tailored versions yet.</p>`}</div>
      <div class="row between" style="margin-top:32px"><div class="eyebrow">My work links · ${S.links.length} of 3</div></div>
      <div class="panel" style="margin-top:8px;padding-top:0;padding-bottom:16px">${S.links.map((l, i) => row(i, `<div class="grow"><div class="row" style="gap:12px"><span class="t-heading-16">${esc(l.label)}</span>${l.def ? `<span class="badge accepted">On by default in messages</span>` : ""}</div><div class="t-body-14">${esc(l.url)}</div>${l.note ? `<div class="t-body-14 muted">${esc(l.note)}</div>` : ""}</div><div class="row">${real() ? "" : btn("Edit", { a: "toast", v: "Editing links isn’t available yet. Remove the link and add it again.", cls: "ghost u" })}${btn("Remove", { a: "dellink", v: i, cls: "ghost u" })}</div>`)).join("")}
      ${S.addingLink ? `<div style="border-top:1px solid var(--border-default);padding-top:16px"><div class="fieldrow"><label class="eyebrow" for="lk-l">Label</label><input id="lk-l" class="fieldbox" data-a="lklabel" data-input placeholder="Portfolio, Case study…"></div><div class="fieldrow"><label class="eyebrow" for="lk-u">URL</label><input id="lk-u" class="fieldbox" data-a="lkurl" data-input placeholder="yoursite.com"></div><div class="row" style="margin-top:8px">${btn("Save link", { a: "savelink", cls: "primary" })}${btn("Cancel", { a: "addlink", cls: "ghost" })}</div></div>` : btn("+ Add a link", { a: "addlink" })}</div>`,
    accounts: `<p class="t-body-14 muted">${real() ? "SeekFolio doesn’t connect to Gmail yet, and never reads your inbox." : "Gmail sends only when you click. SeekFolio never reads your inbox."}</p><div class="panel" style="margin-top:16px;padding-top:0;padding-bottom:0">
      ${[real() ? "" : `<div style="max-width:520px"><div class="row" style="gap:12px"><span class="t-heading-16">Gmail · ${esc(real() ? sync.email() : "ritika.jossan@example.com")}</span><span class="badge ${S.gmail ? "accepted" : ""}">${S.gmail ? "Connected" : "Not connected"}</span></div>
        ${S.gmail ? `<div class="row" style="gap:12px;margin-top:12px"><span class="grow"><b class="t-body-14-m">✓ Send emails you approve</b><br><span class="t-body-14 muted">Only when you click Send or Schedule</span></span><button class="toggle ${S.gmailSend ? "on" : ""}" role="switch" aria-checked="${S.gmailSend}" aria-label="Send emails you approve" data-a="gmailsend"></button></div>` : ""}
        <p class="t-body-14 muted" style="margin-top:12px">Send-only access. SeekFolio can’t read your inbox, labels or contacts. Replies arrive in your Gmail.</p></div>${btn(S.gmail ? "Disconnect" : "Connect Gmail", { a: "gmailtoggle" })}`,
      `<div style="max-width:520px"><div class="row" style="gap:12px"><span class="t-heading-16">LinkedIn searches</span><span class="badge">Opens in your account</span></div><p class="t-body-14 muted" style="margin-top:4px">Each job’s People page opens LinkedIn searches in your own LinkedIn account. SeekFolio does not read LinkedIn and uploads nothing. You copy each message and open LinkedIn yourself.</p>
        <div class="eyebrow" style="margin-top:16px">Your background for LinkedIn searches · from your resume</div><p class="t-body-14" style="margin-top:4px">${real() ? esc([...background().schools, ...background().employers].join(" · ") || "No schools or past employers found in your resume") : "University of Washington · Outline Systems · Brightline"}</p></div>${real() ? "" : `<div class="row">${btn("Edit", { a: "toast", v: "The sample account’s search background can’t be edited.", cls: "ghost u" })}</div>`}`,
      real() ? "" : `<div style="max-width:520px"><div class="row" style="gap:12px"><span class="t-heading-16">Email lookups (Hunter)</span><span class="badge">Built in</span></div><p class="t-body-14 muted" style="margin-top:4px">${hunterLeft} of 25 lookups left this month. Runs only when you open a hiring team. Only verified emails are shown.</p></div>`,
      `<div style="max-width:520px"><div class="t-heading-16">Job sources</div><p class="t-body-14 muted" style="margin-top:4px">${isDemo() ? "Public company job boards" : `${BOARDS.length} company job boards`}${((at) => (at ? `, fetched ${at}` : ""))(live.top(0).at)}.</p></div><span class="badge">Active</span>`,
      `<div style="max-width:520px"><div class="t-heading-16">Your data</div><p class="t-body-14 muted" style="margin-top:4px">${real() ? "What this browser holds. Your account’s data is in Settings." : "Everything stays in this browser."}</p></div><div class="row">${btn("Download my data", { a: "dldata" })}${btn("Delete my data", { a: "delask", cls: "ghost u" })}</div>`].filter(Boolean).map((r, i) => row(i, r)).join("")}
      </div><p class="t-body-14 muted" style="margin-top:16px">${real() ? "SeekFolio can’t send messages or look up emails yet. Copy a message and send it from your own email or LinkedIn." : "With sample data, Gmail, LinkedIn and Hunter are simulated. Nothing is sent."}</p>`,
    settings: `<p class="t-body-14 muted">${real() ? "Your preferences in this browser." : "Your local workspace and sample-data preferences."}</p><div class="panel" style="margin-top:16px"><div class="row between" style="align-items:flex-start;gap:24px"><div><div class="t-body-15-m">Ask before applying with a resume that isn’t tailored</div><p class="t-body-14 muted" style="margin-top:4px">Shows a short reminder when you choose Apply on company site. You can turn it off from the popup too.</p></div><button class="toggle ${S.prefs.askApply ? "on" : ""}" role="switch" aria-checked="${S.prefs.askApply}" aria-label="Ask before applying" data-a="toggleask"></button></div>
      <div class="divider" style="margin-top:24px;padding-top:24px"><div class="t-heading-16">Stored in this browser</div><p class="t-body-15" style="margin-top:8px">${real() ? "Saved jobs, resume versions and messages stay on this device. Applications are saved to your account." : "Saved jobs, applications, resume versions, and messages stay on this device."}${real() ? "" : " Use Demo controls to show screen IDs or reset all starting data."}</p><div style="margin-top:16px">${btn(real() ? "Clear this browser’s data" : "Reset sample data", { a: "reset" })}${btn("Replay onboarding", { a: "nav", v: "welcome", cls: "ghost" })}</div></div></div>${account.settingsBlocks()}`,
  }[cur[0]];
  return `<div class="wrap"><h1 class="t-heading-28">Profile</h1><p class="t-body-15 muted" style="margin-top:8px">Your preferences, original resume, and work links.</p>
    <div class="profile-grid" style="margin-top:32px"><nav class="panel" style="padding:12px" aria-label="Profile sections">${tabs.map(([k, l]) => `<a class="side-tab ${k === cur[0] ? "active" : ""}" href="#/profile/${k}"><span>${l}</span><span>›</span></a>`).join("")}</nav><section>${cur[0] === "fit" ? `<div class="row between" style="margin-bottom:8px;align-items:baseline"><h2 class="t-heading-20">${cur[1]}</h2>${ui.tour == null ? `<button class="link t-body-14" data-a="touropen">How fit rules work</button>` : ""}</div>` : `<h2 class="t-heading-20" style="margin-bottom:8px">${cur[1]}</h2>`}${body}</section></div></div>`;
}

/* ---------------- side sheets ---------------- */
function peopleSheet() {
  const sh = ui.sheet, j = anyJob(sh.id), lw = j.live ? liveWay(j) : null, pp = lw || D.PEOPLE[sh.id] || { know: [], team: [] };
  const home = j.meta.includes("New York") ? "New York" : j.meta.includes("Seattle") ? "Seattle" : "Remote US";
  const f = j.live ? "any" : sh.loc || "near";
  const team = [...pp.team, ...(S.addedPeople[j.id] || [])];
  const inHome = (p) => p.where === home || p.added;
  const know = j.live ? pp.know : real() ? [] : pp.know.filter((p) => f === "any" || (f === "near" ? p.where === home : p.where === "Seattle"));
  const knowShown = sh.allKnow ? know : know.slice(0, 8);
  const shown = f === "any" ? team : f === "near" ? team.filter(inHome) : team.filter((p) => p.where === "Seattle");
  const others = f === "near" ? team.filter((p) => !inHome(p)) : [];
  const card = (p, ask) => `<div class="person">${ava(p)}<div class="grow"><div class="row" style="gap:8px;flex-wrap:wrap"><b class="t-heading-16">${esc(p.name)}</b><span class="eyebrow">${esc(p.degree || p.tag || "")}</span></div>
      <div class="t-body-14 muted">${esc(p.title)}${p.where ? " · Based in " + esc(p.where) : ""}</div>${p.note ? `<div class="t-body-14 muted">${esc(p.note)}</div>` : ""}
      ${ask ? "" : p.email ? `<div class="eyebrow verified" style="margin-top:4px">✓ Verified · Hunter ${p.hunter}%</div>` : `<div class="eyebrow noverify" style="margin-top:4px">No verified email</div>`}</div>
    <div class="row" style="gap:8px;flex-wrap:wrap;justify-content:flex-end">${btn(ask ? "Ask for referral" : "Message", { a: "msg", id: j.id, v: p.id })}${!ask ? "" : p.url ? `<a class="btn ghost" style="text-decoration:none" target="_blank" rel="noopener noreferrer" href="${esc(p.url)}" aria-label="Open ${esc(p.name)}’s profile">in ↗</a>` : btn("in ↗", { a: "toast", v: "Opens their LinkedIn profile in your account (simulated).", cls: "ghost" })}</div></div>`;
  const co = j.company;
  return `<div class="scrim right" data-a="closesheet"><aside class="sheet" role="dialog" aria-modal="true" aria-label="Your way in" data-stop>
    <div class="row between" style="align-items:flex-start"><div><h2 class="t-heading-28">Your way in</h2><p class="t-body-14 muted" style="margin-top:4px">${esc(co)} · ${esc(j.title)} · ${esc(j.live ? j.location || "Location not stated" : j.meta.split(" · ")[2])}</p></div><button class="btn ghost sm" data-a="closesheet" aria-label="Close">✕</button></div>
    <div class="row wrap-row" style="margin-top:16px">${j.live ? "" : [["near", `Near this role · ${home}`], ["me", "Near me · Seattle"], ["any", "Anywhere"]].map(([k, l]) => `<button class="chip ${f === k ? "selected" : ""}" style="height:40px;min-height:40px" data-a="peopleloc" data-v="${k}">${l}</button>`).join("")}</div>
    ${know.length ? `<div class="eyebrow" style="margin-top:24px">You know · ${know.length}</div>
    ${knowShown.map((p) => card(p, true)).join("")}${know.length > knowShown.length ? `<div style="margin-top:8px">${btn(`Show all ${know.length}`, { a: "allknow" })}</div>` : ""}` : ""}
    <div class="eyebrow" style="margin-top:24px">Hiring team · ${shown.length}${f === "near" ? " in " + home : ""}</div>
    ${shown.length ? shown.map((p) => card(p)).join("") : `<p class="t-body-14 muted" style="margin-top:8px">No hiring team found for this filter yet. Try the LinkedIn searches below or add someone you found.</p>`}
    ${others.length ? `<div class="row between" style="margin-top:8px"><p class="t-body-14 muted">${others.length} more outside ${home}: ${others.map((p) => `${esc(p.name)} (${esc(p.title === "Recruiter" ? "Recruiter, " + p.where : p.where)})`).join(" and ")}</p>${btn(sh.more ? "Hide" : "Show", { a: "peoplemore" })}</div>${sh.more ? others.map((p) => card(p)).join("") : ""}` : ""}
    <div class="eyebrow" style="margin-top:24px">Find more on LinkedIn · opens in your account</div>
    <p class="t-body-14 muted" style="margin-top:4px">These searches open in your own LinkedIn account in a new tab. SeekFolio does not read LinkedIn and uploads nothing.</p>
    ${searchLinks(co, background()).map(([l, href]) => `<div class="row between" style="padding:12px 0;border-top:1px solid var(--border-default)"><span class="t-body-14">${esc(l)}</span>${j.live ? `<a class="btn ghost" style="text-decoration:none" target="_blank" rel="noopener noreferrer" href="${esc(href)}">Open ↗</a>` : btn("Open ↗", { a: "toast", v: "Opens a LinkedIn search in your own account (simulated). SeekFolio doesn’t read LinkedIn.", cls: "ghost" })}</div>`).join("")}
    <div style="margin-top:16px">${sh.adding ? `<div class="panel"><div class="t-body-14-m">Add a person</div><input class="fieldbox" style="margin-top:12px" placeholder="Name" aria-label="Name" data-a="addpname" data-input value="${esc(sh.nm || "")}"><input class="fieldbox" style="margin-top:8px" placeholder="Title (optional)" aria-label="Title" data-a="addptitle" data-input value="${esc(sh.tt || "")}"><div class="row" style="margin-top:12px">${btn("Add", { a: "addperson", cls: "primary" })}${btn("Cancel", { a: "addpcancel", cls: "ghost" })}</div></div>` : btn("+ Add a person", { a: "addpstart" })}</div>
    <p class="t-body-14 muted" style="margin-top:24px">Locations are “Based in”, from LinkedIn profiles. Emails come from Hunter and show only when verified.</p></aside></div>`;
}

function resumeSheet() {
  const t = tailorInfo(), j = currentJob(), lines = resumeText(), first = j.company.split(" ")[0];
  return `<div class="scrim right" data-a="closesheet"><aside class="sheet" role="dialog" aria-modal="true" aria-label="Tailored resume preview" data-stop>
    <div class="row between" style="align-items:flex-start"><div><h2 class="t-heading-28">Tailored for ${esc(first)}</h2><p class="t-body-14 muted" style="margin-top:4px">${t.ch.length} changes${real() ? "" : " · Dec 2"} · same layout as your original</p></div><button class="btn ghost sm" data-a="closesheet" aria-label="Close">✕</button></div>
    <div style="margin-top:16px">${check(S.tailor.hl, "Highlight changes", "hlchanges", "")}</div>
    <div class="resume-paper" style="margin-top:12px">${ownLines() ? "" : `<h4 class="r-name">Ritika Jossan</h4>`}${resumeMarkup(lines, { name: !!ownLines(), attrs: (i) => { const c = changeAt(t.ch, i); return { cls: S.tailor.hl && c && ["accepted", "edited"].includes(chStatus(c)) ? "hl" : "" }; } })}</div>
    <p class="t-body-14 muted" style="margin-top:8px">Layout is SeekFolio’s; your words are unchanged.</p>
    <div class="row" style="margin-top:16px">${btn("Download PDF", { a: "pdfresume", cls: "primary" })}${btn("Download Word", { a: "dlresume" })}${btn("Edit changes", { a: "editchanges" })}</div>
    <p class="t-body-14 muted" style="margin-top:12px">Saves as “${real() ? "Resume" : "Ritika Jossan – Resume"} – ${esc(j.company)}” in PDF or Word. Upload this file on the company site.</p></aside></div>`;
}

/* ---------------- compose (Send from Gmail) ---------------- */
// A signed-in account cannot send from here yet: it copies the text and sends it from its own email or LinkedIn.
const CANT_SEND = "SeekFolio can’t send messages yet. Copy it and send it from your own email or LinkedIn.";
const LI_MESSAGING = "https://www.linkedin.com/messaging/";
const linkedinHref = (p) => (/^https:\/\/([a-z]+\.)?linkedin\.com\//i.test(p?.url || "") ? p.url : LI_MESSAGING);
// The clipboard needs a secure page and permission; without it the visitor is told to copy by hand.
function copyText(text, done) {
  const failed = () => toast("Couldn’t copy here. Select the text and copy it yourself.");
  try { const w = navigator.clipboard?.writeText(text); if (!w) return failed(); w.then(() => toast(done), failed); } catch { failed(); }
}
const composeText = (c) => (c.tab === "email" ? `${c.subject}\n\n${c.body}` : `${c.body.split("\n\n")[1] || c.body}`.slice(0, 280));
const allPeople = (jid) => { const j = anyJob(jid); if (!j) return []; const pp = j.live ? liveWay(j) : { know: knowsAt(j), team: D.PEOPLE[jid]?.team || [] }; return [...pp.know, ...pp.team, ...(S.addedPeople[jid] || [])]; };
function initCompose(j, p) {
  const first = p.name.split(" ")[0], isApp = S.apps.some((a) => a.id === j.id + "-app");
  const lead = isApp ? `I just applied for the ${j.title} role.` : `I’m planning to apply for the ${j.title} role.`;
  // For sample people the draft claims nothing beyond a LinkedIn connection.
  const body = p.imported
    ? `Hi ${first},\n\n${lead} We’re connected on LinkedIn, and I’d value your view of the team. If it feels right, would you be open to a referral or a short chat?\n\nThanks,${signoff()}`
    : p.degree
    ? `Hi ${first},\n\n${lead} We worked together at Outline Systems, and I’d value your view of the team. If it feels right, would you be open to a referral or a short chat?\n\nThanks,${signoff()}`
    : `Hi ${first},\n\n${lead} ${j.company}’s ${j.blurb || "work"} is close to my work: at Outline Systems I maintained a shared component library and worked with engineers on accessible interfaces.\n\nI’d love to hear what the team is focused on.\n\nThanks,${signoff()}`;
  return { job: j.id, person: p.id, tab: p.email ? "email" : "linkedin", subject: j.id === "northstar" ? `${j.title} role · accessibility work` : `${j.title} role at ${j.company}`, body, inc: { Portfolio: true, "Case study": false, Resume: false }, liOpened: false };
}
function compose(jid, pid) {
  const j = anyJob(jid), p = allPeople(jid).find((x) => x.id === pid);
  if (!j && jid && !jobById(jid)) return live.detailView(jid);
  if (!j || !p) return jobDetail(jid || "northstar");
  if (!S.compose || S.compose.job !== jid || S.compose.person !== pid) S.compose = initCompose(j, p);
  const c = S.compose, first = p.name.split(" ")[0], t = tailorInfo(), tailored = (!S.tailor.job || S.tailor.job === jid) && t.state === "done";
  const home = p.where || "New York", tz = home !== "Seattle" && p.where;
  const links = [c.inc.Portfolio && "Portfolio: " + S.links[0]?.url, c.inc["Case study"] && "Case study: " + S.links[1]?.url].filter(Boolean);
  const canEmail = S.gmail && p.email;
  const li = `${c.body.split("\n\n")[1] || c.body}`.slice(0, 280);
  return `<div class="wrap" style="max-width:760px"><a class="back t-body-14" data-a="backway" data-v="${jid}" href="#/${jobPath(jid)}">← Your way in</a>
    <h1 class="t-heading-28" style="margin-top:16px">Message ${esc(p.name)}</h1><p class="t-body-14 muted" style="margin-top:4px"><span class="eyebrow">${esc(p.tag || p.degree || "")}</span> · ${esc(p.title)} · ${esc(j.company)}</p>
    <div class="segmented" style="margin-top:24px">${[["email", real() ? "Email · copy" : "Email · send from Gmail"], ["linkedin", "LinkedIn · copy and open"]].map(([k, l]) => `<button class="tab ${c.tab === k ? "active" : ""}" data-a="ctab" data-v="${k}">${l}</button>`).join("")}</div>
    <section class="panel" style="margin-top:16px">
    ${c.tab === "email" ? `
      <div class="fieldrow"><span class="eyebrow">From</span><span class="t-body-14">${esc(meMail())}${real() ? "" : ` · <span class="eyebrow ${S.gmail ? "verified" : "noverify"}">${S.gmail ? "Gmail connected" : "Gmail not connected"}</span>`}</span></div>
      <div class="fieldrow"><span class="eyebrow">To</span><span class="t-body-14">${p.email ? `${esc(p.email)} · <span class="eyebrow verified">✓ Verified · Hunter ${p.hunter}%</span>` : `<span class="noverify">No verified email for ${esc(first)}. SeekFolio only shows emails it can verify.</span> <button class="link" data-a="ctab" data-v="linkedin">Use LinkedIn instead</button>`}</span></div>
      <div class="fieldrow"><span class="eyebrow">Subject</span><input class="fieldbox" aria-label="Subject" data-a="csub" data-input value="${esc(c.subject)}"></div>` : `<p class="t-body-14 muted">${real() ? "Copy this note, open LinkedIn in your own account, then paste it and send it yourself." : "SeekFolio copies this note and opens LinkedIn in your account. You paste it and send it yourself."}</p>`}
      <div class="eyebrow" style="margin-top:16px">AI draft · You approve <span class="muted">· Based on: your resume + the posting</span></div>
      <textarea class="fieldbox" style="margin-top:8px" rows="${c.tab === "email" ? 9 : 5}" aria-label="Message" data-a="cbody" data-input>${esc(c.tab === "email" ? c.body : li)}</textarea>
      ${c.tab === "email" && links.length ? `<p class="t-body-14 muted" style="margin-top:8px">${links.map(esc).join(" · ")}</p>` : ""}
      <div class="row wrap-row" style="margin-top:12px">${btn("Shorter", { a: "cshort" })}${btn("More formal", { a: "cformal" })}${real() ? "" : btn("Ask AI to edit", { a: "askai" })}</div>
      ${c.tab === "email" ? `<div class="eyebrow" style="margin-top:24px">Include</div><div class="row wrap-row" style="margin-top:8px">${[["Portfolio", "Portfolio"], ["Case study", "Case study"], ["Resume", tailored ? "Tailored resume (PDF)" : "Original resume (PDF)"]].map(([k, l]) => `<button class="chip ${c.inc[k] ? "selected" : ""}" style="height:40px;min-height:40px" data-a="cinc" data-v="${k}">${c.inc[k] ? "✓" : "+"} ${l}</button>`).join("")}</div>` : ""}
      ${tz && c.tab === "email" ? `<p class="t-body-14 muted" style="margin-top:16px">It’s 7:40 PM in ${esc(home)}. Best time: 9:00 AM their time, tomorrow.</p>` : ""}
      ${real() ? `<p class="t-body-14 banner" role="note" style="margin-top:24px">${CANT_SEND}</p>` : ""}
      <div class="row wrap-row" style="margin-top:${real() ? 16 : 24}px">${real()
        ? `${btn("Copy message", { a: "ccopy", cls: "primary" })}${c.tab === "linkedin" ? `<a class="btn" style="text-decoration:none" target="_blank" rel="noopener noreferrer" href="${esc(linkedinHref(p))}">${linkedinHref(p) === LI_MESSAGING ? "Open LinkedIn messages ↗" : `Open ${esc(first)}’s LinkedIn ↗`}</a>${btn("I sent it", { a: "lisent" })}` : ""}${btn("Save draft", { a: "csave", cls: "ghost u" })}`
        : c.tab === "email"
        ? `${btn("Schedule · 9:00 AM ET", { a: "csend", v: "sched", cls: tz ? "primary" : "", dis: !canEmail })}${btn("Send now", { a: "csend", v: "now", cls: tz ? "" : "primary", dis: !canEmail })}${btn("Save draft", { a: "csave", cls: "ghost u" })}`
        : `${btn("Copy and open LinkedIn ↗", { a: "cli", cls: "primary" })}${c.liOpened ? btn("I sent it", { a: "lisent" }) : ""}${btn("Save draft", { a: "csave", cls: "ghost u" })}`}</div>
      <p class="t-body-14 muted" style="margin-top:16px">${real() ? (c.tab === "email" ? "Nothing is sent from SeekFolio. SeekFolio never reads your email." : "Nothing is sent from SeekFolio. After you send it on LinkedIn, tap “I sent it” so Applied can show it.") : c.tab === "email" ? "Nothing is sent until you click. It goes from your Gmail and shows in your Sent folder. Replies arrive in your Gmail. SeekFolio never reads them." : "Nothing is sent by SeekFolio. After you send it on LinkedIn, tap “I sent it” so Applied can show it."}</p>
    </section></div>`;
}

/* ---------------- onboarding ---------------- */
const STEPS = ["resume", "check", "rules"];
function onbShell(step, inner, opts = {}) {
  const n = STEPS.indexOf(step) + 1;
  const fade = ui.onbSlide !== step; ui.onbSlide = step; // fade the panel only when the step changes
  // The form comes first in the page so focus starts there; CSS puts the "how this step works" panel on the left.
  return `<div class="onb onb-split"><header class="onb-head"><a class="logo" href="#/welcome"><img src="assets/logo-mark.svg" alt=""><span>Seek<b>Folio</b></span></a>${n && !sync.required() ? `<button class="btn ghost u" data-a="finishlater">Save and finish later</button>` : ""}</header>
    <main class="onb-body ${opts.wide ? "wide" : ""}">${n ? `<div class="eyebrow">Step ${n} of ${STEPS.length}</div><div class="stepbar" aria-hidden="true">${STEPS.map((_, i) => `<span class="${i < n ? "on" : ""}"></span>`).join("")}</div>` : ""}${inner}</main>${renderSlide({ step, real: real(), esc, fade })}</div>`;
}
const promises = ["SeekFolio never sends a message for you and never reads your inbox.", "You approve every resume change. Nothing untrue is added.", "You apply on the company site. SeekFolio never submits for you."];
function onboarding(step) {
  const o = S.onb, pf = o.profile;
  const nav = (back, next, label = "Continue", dis = false) => `<div class="row between" style="margin-top:32px">${btn("Back", { a: "nav", v: back, cls: "ghost" })}${btn(label, { a: "nav", v: next, cls: "primary", dis })}</div>`;
  if (step === "welcome") { const a = agree(), ok = real() || (a.age && a.terms);
    return onbShell("welcome", `<div class="eyebrow brand">For tech job seekers</div><h1 class="t-display-40" style="margin-top:12px">Find the right jobs. Apply with your real experience.</h1>
      <p class="t-body-15 muted" style="margin-top:16px">SeekFolio finds jobs that fit your rules, helps tailor your resume with your own words, and shows who you know.</p>
      ${real() ? "" : `<div style="margin-top:24px;max-width:480px">${check(a.age, "I am 18 or older", "agreeage", "")}${check(a.terms, "I agree to the Terms and have read the Privacy Notice", "agreeterms", "")}<p class="t-body-14 muted">Read the <a class="link" href="/terms.html" target="_blank" rel="noopener">Terms</a> and the <a class="link" href="/privacy.html" target="_blank" rel="noopener">Privacy Notice</a>.</p></div>`}
      <div style="margin-top:24px;display:flex;flex-direction:column;gap:12px;max-width:360px">${!googleSignInOffered() ? btn("Continue", { a: "nav", v: "onb/resume", cls: "primary", dis: !ok }) : `${btn("Continue with Google", { a: "nav", v: "onb/resume", cls: "primary", dis: !ok })}${btn("Continue with email", { a: "nav", v: "onb/resume", dis: !ok })}`}</div>
      ${real() ? "" : `<p class="t-body-14 muted" style="margin-top:12px">Signing in does not connect Gmail. You choose that later, and it is send-only.</p>`}
      <div style="margin-top:32px">${promises.map((p) => `<div class="row" style="gap:12px;padding:6px 0"><span class="brand-text">✓</span><span class="t-body-15">${p}</span></div>`).join("")}</div>
      <p class="t-body-14 muted" style="margin-top:32px"><a class="link" href="#/today">Already have an account? Log in</a></p>`); }
  if (step === "resume") { const typed = o.file === "typed", name = typed ? "Typed experience" : o.file === "file" ? "Ritika_Jossan_Resume.docx" : o.file;
    const zone = ui.reading ? `<div class="t-heading-16" role="status">Reading your resume…</div>`
      : ui.fromServer && o.file && !typed ? `<div class="t-heading-16" role="status">✓ You already have a resume: ${esc(o.file)}. Replace it or continue.</div>`
      : o.file ? `<div class="t-heading-16">✓ ${esc(name)}</div><p class="t-body-14 muted" style="margin-top:4px">${typed ? (real() ? "You’ll type your details next." : "Sample text used for the sample account.") : o.file === "file" ? "1 page · parsed as text" : "parsed as text"}</p>`
      : `<div class="t-body-15">Drop your resume here</div><p class="t-body-14 muted" style="margin-top:4px">PDF or Word, up to 5 MB. Read in this browser. Never uploaded.</p>${o.err ? `<p class="t-body-14" role="alert" style="margin-top:8px;color:var(--danger-text, #b3261e)">${esc(o.err)}</p>` : ""}<div style="margin-top:16px">${resumePick(o.err ? "Choose another file" : "Choose file")}</div>`;
    return onbShell("resume", `<h1 class="t-heading-28">Upload your resume</h1><p class="t-body-15 muted" style="margin-top:8px">We read it to fill in your profile. You can fix anything next.</p>
      <div class="dropzone ${o.file ? "done" : ""}" data-drop="resume" style="margin-top:24px">${zone}</div>${resumeNote()}
      <div class="row wrap-row" style="margin-top:12px;gap:16px">${o.file && !typed && !ui.reading ? resumePick("Choose a different file", "ghost u") : ""}<button class="link t-body-14" data-a="onbfile" data-v="typed">Type your experience instead</button>${real() || o.file ? "" : `<button class="link t-body-14" data-a="onbfile" data-v="file">Use a sample resume</button>`}</div>${nav("welcome", "onb/check", "Continue", !o.file || ui.reading)}`); }
  if (step === "check") { const own = real() && (!o.file || o.file === "typed");
    return onbShell("check", `<h1 class="t-heading-28">${real() ? "Your details" : "Is this you?"}</h1><p class="t-body-15 muted" style="margin-top:8px">${own ? "Fill in what you like. You can change it later." : "We filled this in from your resume. Change anything that’s off."}</p>
      <section class="panel" style="margin-top:24px">${[["name", "Name"], ["title", "Current title"], ["loc", "Location"], ["years", "Years"], ["site", "Portfolio"], ["email", "Email"]].map(([k, l]) => `<div class="fieldrow"><label class="eyebrow" for="pf-${k}">${l}</label><input id="pf-${k}" class="fieldbox" data-a="onbfield" data-k="${k}" data-input value="${esc(pf[k])}"></div>`).join("")}</section>
      <section class="panel" style="margin-top:16px"><div class="row between"><h2 class="t-heading-16">${own ? "Your skills" : "Skills we found"}</h2><span class="eyebrow">${o.skills.length} ${own ? "added" : "found"}</span></div><p class="t-body-14 muted" style="margin-top:4px">${own ? "Add the skills you really have." : "Only skills from your resume. Remove any that aren’t right."}</p>
        <div class="chip-stack" style="margin-top:12px">${o.skills.map((s) => `<button class="chip selected" data-a="onbskilldel" data-v="${esc(s)}" aria-label="Remove ${esc(s)}">${esc(s)}<span class="x">✕</span></button>`).join("")}</div>
        <div class="row" style="margin-top:12px;gap:8px"><input class="fieldbox" style="max-width:260px" placeholder="Add a skill you really have" aria-label="Add a skill" data-a="onbnewskill" data-input value="${esc(o.newSkill)}">${btn("+ Add a skill", { a: "onbaddskill" })}</div></section>${nav("onb/resume", "onb/rules", "Looks right, continue")}`); }
  if (step === "rules") { let f = fitFields().split('<div class="divider" style="margin-top:24px;padding-top:16px"><button')[0];
    f = f.replace('<label class="field-label t-body-14">Salary floor</label>', `<div class="row between t-body-14-m" style="margin-top:16px"><span>Work setup</span></div><div class="row wrap-row" style="gap:16px">${["Remote", "Hybrid", "On-site"].map((k) => check(o.setup[k], k, "onbsetup", k)).join("")}</div><label class="field-label t-body-14">Salary floor</label>`);
    return onbShell("rules", `<h1 class="t-heading-28">What are you looking for?</h1><p class="t-body-15 muted" style="margin-top:8px">These five rules decide which jobs fit. Job titles decide which jobs appear. You can change them any time.</p><section class="panel" style="margin-top:24px">${f}</section>${nav("onb/check", "onb/finding", "Find my matches")}`, { wide: true }); }
  if (step === "finding") { const items = [[real() ? "Read your details" : "Read your resume", ""], ["Set your fit rules", ""], isDemo() ? ["Searching company job boards", ""] : [`Searching ${BOARDS.length} company job boards`, `Checked ${Math.min(ui.prog * 8, BOARDS.length)} of ${BOARDS.length}`], ["Checking each posting", ""]];
    return onbShell("finding", `<h1 class="t-heading-28">Finding matches…</h1><p class="t-body-15 muted" style="margin-top:8px">This takes a moment. You can leave this page open.</p><section class="panel" style="margin-top:24px">${items.map(([l, sub], i) => `<div class="prog"><span class="dot ${i < ui.prog ? "done" : i === ui.prog ? "now" : ""}">${i < ui.prog ? "✓" : i === ui.prog ? "●" : ""}</span><span class="t-body-15 grow">${l}</span>${i === ui.prog && sub ? `<span class="eyebrow">${sub}</span>` : ""}</div>`).join("")}</section>`); }
  if (step === "ready" && real()) { const top = live.top(3), rows = top.rows;
    const list = rows.length ? `<p class="t-body-15" style="margin-top:8px">${rows.length === 1 ? "Your top posting so far" : `Your top ${rows.length} postings so far`}, sorted by how many of your rules fit.</p><div class="stack" style="margin-top:24px">${rows.map(({ j, summary }) => `<button class="panel app-row" data-a="liveopen" data-v="${esc(j.id)}"><div class="row" style="gap:16px">${mono(j.company.slice(0, 2).toUpperCase(), j.company, j.logoDomain)}<div class="grow"><div class="t-heading-16">${esc(j.company)}</div><div class="t-body-14 muted">${esc(j.title)}</div><div class="t-body-14" style="margin-top:4px">${summary}</div></div></div></button>`).join("")}</div>`
      : `<p class="t-body-15" style="margin-top:8px">Your matches are ready on the Jobs page.</p>`;
    return onbShell("ready", `<h1 class="t-heading-28">You’re set</h1>${list}
      <section class="panel" style="margin-top:24px"><h2 class="t-heading-16">How SeekFolio works with you</h2>${promises.slice(1).map((p) => `<div class="row" style="gap:12px;padding:6px 0"><span class="brand-text">✓</span><span class="t-body-14">${p}</span></div>`).join("")}</section>
      <div style="margin-top:32px">${btn(rows.length ? "See all my matches →" : "Go to Jobs →", { a: "nav", v: "jobs", cls: "primary" })}</div>`); }
  if (step === "ready") { const news = D.JOBS.filter((j) => j.status === "new"), know = news.filter((j) => wayText(j).startsWith("you know")).length;
    return onbShell("ready", `<h1 class="t-heading-28">You’re set</h1><p class="t-body-15" style="margin-top:8px">We found ${news.length} matches for you, ${esc(pf.name.split(" ")[0])}. All ${news.length} fit your 5 rules. ${real() ? "Open any job to search LinkedIn for people you may know there." : `${know} of them ${know === 1 ? "has" : "have"} people you know.`}</p>
      <div class="stack" style="margin-top:24px">${["kestrel", "tidepool"].map(jobById).map((j) => `<div class="panel"><div class="row" style="gap:16px">${mono(j.mono, j.company)}<div class="grow"><div class="t-heading-16">${esc(j.company)}</div><div class="t-body-14 muted">${esc(j.title)}${wayText(j).startsWith("you know") ? " · " + esc(wayText(j)) : ""}</div></div>${match(j.match)}</div></div>`).join("")}<p class="t-body-14 muted">+ ${news.length - 2} more in your list</p></div>
      <section class="panel" style="margin-top:24px"><h2 class="t-heading-16">How SeekFolio works with you</h2>${promises.map((p) => `<div class="row" style="gap:12px;padding:6px 0"><span class="brand-text">✓</span><span class="t-body-14">${p}</span></div>`).join("")}</section>
      <div style="margin-top:32px">${btn("See my matches →", { a: "nav", v: "jobs", cls: "primary" })}</div>`); }
  return onboarding("welcome");
}

function confirmModal() {
  const m = ui.modal;
  return `<div class="scrim" data-a="closemodal"><div class="modal" role="dialog" aria-modal="true" aria-label="${esc(m.title)}" data-stop><h2 class="t-heading-20">${esc(m.title)}</h2><p class="t-body-15 muted" style="margin-top:12px">${esc(m.body)}</p><div class="row" style="margin-top:24px">${btn(m.ok, { a: m.act, id: m.id, v: m.id, cls: "primary" })}${btn("Cancel", { a: "closemodal", cls: "ghost" })}</div></div></div>`;
}

function fitSide() {
  const el = document.querySelector(".job-two .side-fit"); if (!el) return;
  // Above 1100px the card ends clear of the assistant button (FIT_CLEAR, the same 92px as styles.css) with its footer pinned,
  // but only while the rules above the footer keep at least FIT_RULES_MIN of room (fit-layout.js). Otherwise the card takes
  // its natural height with the footer after the rules (.fit-natural), so the footer never covers them.
  // The sticky top (16px, or 80px under the header) is read from the CSS, so a natural card scrolled up is judged as it would stick.
  const foot = el.querySelector(".side-foot")?.offsetHeight || 0, top = Math.max(parseFloat(window.getComputedStyle(el).top) || 16, el.getBoundingClientRect().top);
  const pin = window.innerWidth > 1100 && fitPinned(window.innerHeight, top, foot);
  el.classList.toggle("fit-natural", window.innerWidth > 1100 && !pin);
  el.style.height = pin ? window.innerHeight - top - FIT_CLEAR + "px" : "";
}
window.addEventListener("scroll", fitSide, { passive: true }); window.addEventListener("resize", fitSide);

/* ---------------- render ---------------- */
// Put the caret back in the Country search box after a re-render, and keep the highlighted option in view.
function focusCombo() {
  const i = document.querySelector('[role="combobox"][data-a="ddsearch"]'); if (!i) return;
  i.focus(); i.setSelectionRange(i.value.length, i.value.length);
  document.querySelector('.dd-opt[data-active="true"]')?.scrollIntoView?.({ block: "nearest" });
}

// Nothing is drawn until the sign-in check has answered: until then the page does not know whose data to show.
let signInKnown = false;
function render() {
  if (!signInKnown) return;
  const [r, p, p2] = route(); const y = window.scrollY;
  const onb = r === "welcome" || r === "onb";
  if (sync.required() && !onb) { go("welcome"); return; } // an account with no confirmed rules finishes onboarding first
  if (onb && p === "finding" && !ui.findTimer) { ui.prog = 0; ui.findTimer = setInterval(() => { ui.prog++; if (ui.prog >= 5) { clearInterval(ui.findTimer); ui.findTimer = null; if (route()[1] === "finding") go(real() ? "today" : "onb/ready"); } else render(); }, 700); }
  if (!(onb && p === "finding") && ui.findTimer) { clearInterval(ui.findTimer); ui.findTimer = null; }
  const cur = { today: "today", jobs: "jobs", job: "jobs", message: "jobs", tailor: "jobs", cover: "jobs", live: "jobs", applied: "applied", app: "applied", profile: "profile" }[r] || "today";
  const view = { today: today, jobs: () => live.jobsView(), live: () => live.detailView(p), job: () => jobDetail(p), message: () => compose(p, p2), tailor, cover, applied, app: () => appDetail(p), profile: () => profile(p || S.profileTab) }[r] || today;
  // Clarity records page text for visitors who allow it, so the app is masked by default: index.html puts
  // data-clarity-mask on #app and nothing below it is unmasked. It used to be set on <body> only while a
  // resume was being read or stored, which left the cover letter, an application's notes, the resume preview
  // and the email address in Settings recordable for everyone else. Set again here so it survives a rebuilt
  // root element; the consent banner lives outside #app and stays visible.
  document.getElementById("app").setAttribute("data-clarity-mask", "true");
  document.getElementById("app").innerHTML = (real() ? "" : `<p class="t-body-14 banner" role="note" style="margin:0;border-radius:0;justify-content:center;text-align:center">You’re looking at sample data.&nbsp;<a class="link" href="/login.html">Sign in</a>&nbsp;to use your own resume and real matches.</p>`) + (onb ? onboarding(r === "welcome" ? "welcome" : p || "resume") : header(cur) + `<main class="page">${view()}</main>` + footerHtml())
    + (ui.modal?.type === "apply" ? applyModal() : ui.modal?.type === "followup" ? followupModal() : ui.modal?.type === "confirm" ? confirmModal() : "")
    + account.termsNotice()
    + (ui.sheet?.type === "people" ? peopleSheet() : ui.sheet?.type === "resume" ? resumeSheet() : "")
    + (ui.toast ? `<div class="toast" role="status">${esc(ui.toast.msg)} ${ui.toast.undo ? `<button class="link" style="color:#fff;margin-left:12px" data-a="undo">Undo</button>` : ""}</div>` : "")
    + (real() ? "" : `<button class="demo-btn" data-a="demo" aria-label="Demo controls"><img src="assets/grid.svg" alt=""></button>${ui.demo ? `<div class="panel" style="position:fixed;left:16px;bottom:56px;z-index:11;padding:12px"><div class="eyebrow" style="margin-bottom:8px">Demo controls</div>${real() ? "" : `<p class="t-body-14 muted" style="max-width:220px;margin-bottom:8px">Job postings are real. People, resume and history are sample data.</p>`}<div class="stack" style="gap:8px;margin:0">${btn("Replay onboarding", { a: "nav", v: "welcome" })}${btn("Reset sample data", { a: "reset" })}</div></div>` : ""}`);
  window.scrollTo(0, y); fitSide(); restoreRails(); assistant?.show(!onb); save(); sync.watch(S);
}

/* ---------------- actions ---------------- */
const A = {
  nav: (el) => { if (el.dataset.v === "onb/finding") sync.pushFitRules(S); if (el.dataset.v === "onb/rules") sync.pushProfile(S); go(el.dataset.v); }, // "Find my matches" finishes onboarding
  bubblepause: (el) => { el.textContent = togglePause() ? "Play" : "Pause"; },
  ddtoggle: (el) => { const key = el.dataset.v; ui.dd = ui.dd === key ? null : key; ui.ddq = ""; ui.ddi = 0; render(); document.querySelector(ui.dd ? (["country", "region", "city"].includes(key) ? '[data-a="ddsearch"]' : '.dd-opt[aria-selected="true"], .dd-opt') :`[data-a="ddtoggle"][data-v="${key}"]`)?.focus(); },
  ddpick: (el) => { const key = el.dataset.for; ui.dd = null; A[key]?.({ value: el.dataset.v, dataset: { a: key } }); render(); document.querySelector(`[data-a="ddtoggle"][data-v="${key}"]`)?.focus(); },
  fitopen: () => { ui.fitOpen = !ui.fitOpen; render(); },
  readsopen: () => { ui.readsOpen = !ui.readsOpen; render(); },
  toast: (el) => toast(el.dataset.v),
  demo: () => { ui.demo = !ui.demo; render(); },
  reset: () => { S = fresh(); if (real()) blankSamples(); ui = { modal: null, sheet: null, toast: null, demo: false, prog: 0, findTimer: null }; go("today"); render(); toast(real() ? "This browser’s data was cleared." : "Sample data reset."); },
  title: (el) => { S.titles[el.dataset.v] = !S.titles[el.dataset.v]; render(); },
  addtitle: () => toast("Adding your own titles isn’t available yet. Pick from the list."),
  addskill: () => { Object.assign(ui, { addingSkill: true, newSkill: "", skillErr: "", alsoResume: false }); render(); document.getElementById("fit-newskill")?.focus(); },
  fitnewskill: (el) => { ui.newSkill = el.value; },
  fitskillresume: () => { ui.alsoResume = !ui.alsoResume; render(); },
  fitskillcancel: () => { Object.assign(ui, { addingSkill: false, newSkill: "", skillErr: "" }); render(); document.querySelector('[data-a="addskill"]')?.focus(); },
  fitskilladd: () => {
    const v = (ui.newSkill || "").trim().replace(/\s+/g, " ").slice(0, MAX_SKILL_LEN);
    if (!v) { ui.skillErr = "Type a skill first."; render(); return; }
    if (mustSkills().list.some((k) => k.toLowerCase() === v.toLowerCase())) { ui.skillErr = `${v} is already in the list.`; render(); return; }
    const toResume = ui.alsoResume && !!ownLines();
    S.addedSkills = [...(S.addedSkills || []), v];
    if (!S.onb.skills.some((k) => k.toLowerCase() === v.toLowerCase())) S.onb.skills.push(v);
    S.skills[v] = tickedCount() < MAX_MUST;
    Object.assign(ui, { addingSkill: false, newSkill: "", skillErr: "", alsoResume: false });
    sync.pushProfile(S);
    if (toResume) addSkillToResume(v); else render();
  },
  // Removing a skill from the list takes it out of the fit rules and the profile, never out of the resume.
  fitskilldel: (el) => {
    const v = el.dataset.v, low = v.toLowerCase();
    S.addedSkills = (S.addedSkills || []).filter((k) => k.toLowerCase() !== low);
    S.onb.skills = S.onb.skills.filter((k) => k.toLowerCase() !== low);
    delete S.skills[v]; sync.pushProfile(S); render();
  },
  fitskillconsent: async () => {
    const v = ui.skillConsent; if (!v || !ui.resumeTick) return;
    try { await sync.grant("resume_storage"); } catch { toast("Couldn’t save your choice. Try again."); return; }
    ui.skillConsent = null; ui.resumeTick = false; await addSkillToResume(v);
  },
  fitskillnoconsent: () => { ui.skillConsent = null; render(); },
  touropen: () => { ui.tour = 0; render(); tourFocus(); },
  tournext: () => { ui.tour = Math.min(TOUR.length - 1, ui.tour + 1); render(); tourFocus(); },
  tourback: () => { ui.tour = Math.max(0, ui.tour - 1); render(); tourFocus(); },
  tourclose: () => tourClose(),
  skill: (el) => { const k = el.dataset.v; if (!S.skills[k] && tickedCount() >= MAX_MUST) return; S.skills[k] = !S.skills[k]; render(); },
  more: () => { S.more = !S.more; render(); },
  moreRule: (el) => { S.moreRules[el.dataset.v] = !S.moreRules[el.dataset.v]; render(); },
  h1b: () => { S.h1b = !S.h1b; render(); },
  ddsearch: (el) => { ui.ddq = el.value; ui.ddi = 0; render(); focusCombo(); },
  country: (el) => { S.country = el.value; S.region = ""; S.city = ""; render(); },
  region: (el) => { S.region = el.value; S.city = ""; render(); },
  city: (el) => { S.city = el.value; render(); },
  level: (el) => { S.level = el.value; render(); }, exp: (el) => { S.exp = el.value; render(); }, loc: (el) => { S.loc = el.value; render(); },
  salary: (el) => { S.salary = el.value; render(); }, auth: (el) => { S.auth = el.value; render(); }, sort: (el) => { S.sort = el.value; render(); },
  query: (el) => { S.query = el.value; clearTimeout(A.qt); A.qt = setTimeout(() => { render(); const i = document.querySelector("[data-a=query]"); i.focus(); i.setSelectionRange(i.value.length, i.value.length); }, 250); },
  filter: (el) => { const f = el.dataset.v; if (["Industry", "Company size"].includes(f)) return toast(`The sample jobs have no ${f.toLowerCase()} data.`); S.openFilter = S.openFilter === f ? null : f; render(); },
  setfilter: (el) => { const [f, o] = el.dataset.v.split("|"); S.filters[f] = o; S.openFilter = null; render(); },
  jobtab: (el) => { S.tab = el.dataset.v; render(); },
  openjob: (el) => go("job/" + el.dataset.v),
  savejob: (el) => { const j = jobById(el.dataset.v); S.jobState[j.id] = jobStatus(j) === "saved" ? "new" : "saved"; render(); },
  hidejob: (el) => { const j = jobById(el.dataset.v), prev = jobStatus(j); S.jobState[j.id] = "hidden"; A._undo = () => { S.jobState[j.id] = prev; }; toast(`${j.company} hidden.`, true); },
  undo: () => { A._undo?.(); ui.toast = null; render(); },
  people: (el) => { const id = el.dataset.id; if (jobById(id)) S.lookups[id] = true; ui.sheet = { type: "people", id, loc: "near", more: false }; render(); },
  closesheet: () => { ui.sheet = null; render(); },
  peopleloc: (el) => { ui.sheet.loc = el.dataset.v; render(); },
  peoplemore: () => { ui.sheet.more = !ui.sheet.more; render(); },
  addpstart: () => { ui.sheet.adding = true; render(); }, addpcancel: () => { ui.sheet.adding = false; render(); },
  addpname: (el) => { ui.sheet.nm = el.value; }, addptitle: (el) => { ui.sheet.tt = el.value; },
  addperson: () => { const sh = ui.sheet, n = (sh.nm || "").trim(); if (!n) return toast("Add a name first."); (S.addedPeople[sh.id] ||= []).push({ id: "add" + Date.now(), ini: n.split(/\s+/).map((w) => w[0]).join("").slice(0, 2).toUpperCase(), name: n, title: (sh.tt || "").trim() || "Added by you", tag: "ADDED BY YOU", added: true, note: "No email on file. Message them on LinkedIn." }); sh.adding = false; sh.nm = sh.tt = ""; render(); },
  msg: (el) => { const j = anyJob(el.dataset.id), p = allPeople(j.id).find((x) => x.id === el.dataset.v); S.compose = initCompose(j, p); ui.sheet = null; go(`message/${j.id}/${p.id}`); },
  backway: (el, e) => { e.preventDefault(); ui.sheet = { type: "people", id: el.dataset.v, loc: "near", more: false }; go(jobPath(el.dataset.v)); render(); },
  ctab: (el) => { S.compose.tab = el.dataset.v; render(); },
  csub: (el) => { S.compose.subject = el.value; }, cbody: (el) => { if (S.compose.tab === "email") S.compose.body = el.value; },
  cinc: (el) => { S.compose.inc[el.dataset.v] = !S.compose.inc[el.dataset.v]; render(); },
  cshort: () => { const c = S.compose, ps = c.body.split("\n\n"); if (ps.length > 3) c.body = [ps[0], ps[1].split(/(?<=\.) /)[0], ps[ps.length - 1]].join("\n\n"); render(); },
  cformal: () => { const c = S.compose; c.body = c.body.replace(/^Hi /, "Dear ").replace(/Thanks,/, "Sincerely,"); render(); },
  csave: () => toast("Draft saved in this browser. Nothing was sent."),
  ccopy: () => copyText(composeText(S.compose), "Copied. Paste it into your own email or LinkedIn and send it from there."),
  csend: (el) => { const c = S.compose, j = anyJob(c.job), p = allPeople(c.job).find((x) => x.id === c.person), sched = el.dataset.v === "sched"; if (real() || !S.gmail || !p.email) return;
    const extra = [c.inc.Portfolio && "Portfolio: " + S.links[0]?.url, c.inc["Case study"] && "Case study: " + S.links[1]?.url].filter(Boolean).join(" · ");
    const m = { job: c.job, to: `To ${p.name} · ${p.tag || p.title}`, when: sched ? "Dec 5 · 9:00 AM ET (scheduled)" : "Dec 4", text: (c.body + (extra ? " " + extra : "")).replace(/\n+/g, " "), channel: "Gmail" };
    S.messages.push(m); S.compose = null; go("job/" + c.job);
    if (sched) { A._undo = () => { S.messages = S.messages.filter((x) => x !== m); }; toast(`Sample only: scheduled to ${p.name} for 9:00 AM ET. Nothing will be sent.`, true); } else toast(`Sample only: nothing was sent to ${p.name}.`); },
  cli: () => { if (real()) return; const c = S.compose; navigator.clipboard?.writeText(c.body.split("\n\n")[1] || c.body); c.liOpened = true; toast("Copied. The sample account doesn’t open LinkedIn. Nothing was sent."); },
  lisent: () => { const c = S.compose, p = allPeople(c.job).find((x) => x.id === c.person); S.messages.push({ job: c.job, to: `To ${p.name} · LinkedIn`, when: stamp(), text: (c.body.split("\n\n")[1] || c.body).replace(/\n+/g, " "), channel: "LinkedIn" }); S.compose = null; go(jobPath(c.job)); toast("Noted: you sent it on LinkedIn."); },
  viewresume: () => { ui.sheet = { type: "resume" }; render(); },
  editchanges: () => { ui.sheet = null; go("tailor"); },
  applywith: (el) => { S.applyWith = el.dataset.v; render(); },
  closedx: (el) => { S.closedDismissed[el.dataset.v] = true; render(); },
  showvisa: () => { S.showVisa = !S.showVisa; render(); },
  loosen: () => { S.salary = D.SALARY[0]; render(); }, alltitles: () => { D.TITLES.forEach((t) => { S.titles[t] = true; }); render(); },
  editrules: () => { ui.rulesOpen = true; render(); document.querySelector(".rules-panel")?.scrollIntoView({ behavior: "smooth", block: "start" }); },
  rulestoggle: () => { ui.rulesOpen = !ui.rulesOpen; render(); },
  gmailtoggle: () => { S.gmail = !S.gmail; render(); }, gmailsend: () => { S.gmailSend = !S.gmailSend; render(); },
  openver: (el) => { if (el.dataset.v === "northstar") { S.current = "northstar"; go("tailor"); } else toast("Only the Northstar Studio version opens in the sample account."); },
  delver: (el) => { S.versionsDeleted[el.dataset.v] = true; render(); },
  dldata: () => download("seekfolio-data.json", JSON.stringify(S, null, 2), "application/json"),
  delask: () => { ui.modal = { type: "confirm", title: "Delete my data?", body: "This clears saved jobs, applications, resume versions and messages stored in this browser. It can’t be undone.", ok: "Delete my data", act: "reset", id: "" }; render(); },
  onbfile: (el) => { S.onb.file = el.dataset.v; S.onb.err = ""; ui.fromServer = false; render(); },
  agreeage: () => { const a = agree(); a.age = !a.age; setPendingTerms(a.age && a.terms); render(); },
  agreeterms: () => { const a = agree(); a.terms = !a.terms; setPendingTerms(a.age && a.terms); render(); },
  resumetick: () => { ui.resumeTick = !ui.resumeTick; render(); },
  resumefile: (el) => { const f = el.files[0]; el.value = ""; readResume(f); },
  allknow: () => { ui.sheet.allKnow = true; render(); },
  onbfield: (el) => { S.onb.profile[el.dataset.k] = el.value; sync.pushProfile(S); },
  onbskilldel: (el) => { S.onb.skills = S.onb.skills.filter((x) => x !== el.dataset.v); sync.pushProfile(S); render(); },
  onbnewskill: (el) => { S.onb.newSkill = el.value; },
  onbaddskill: () => { const v = S.onb.newSkill.trim(); if (v && !S.onb.skills.includes(v)) S.onb.skills.push(v); S.onb.newSkill = ""; sync.pushProfile(S); render(); },
  onbsetup: (el) => { S.onb.setup[el.dataset.v] = !S.onb.setup[el.dataset.v]; render(); },
  finishlater: () => { go("today"); toast("Progress saved. You can finish setup any time."); },
  apply: () => { if ((tailorInfo().state !== "done" || S.applyWith === "original") && S.prefs.askApply) { ui.modal = { type: "apply" }; render(); } else A.applyanyway(); },
  modaltailor: () => { ui.modal = null; go("tailor"); },
  noask: () => { S.prefs.askApply = false; A.applyanyway(); },
  applyanyway: () => { const j = jobById(S.current); ui.modal = null; if (!S.opened.some((o) => o.id === j.id)) S.opened.push({ id: j.id, company: j.company, title: j.title }); S.jobState[j.id] = "progress"; window.open(`company.html?job=${j.id}`, "_blank", "noopener"); toast(`Opened ${j.company}’s application page (sample). SeekFolio will ask if you applied.`); },
  closemodal: () => { ui.modal = null; render(); },
  dismiss: (el) => { const id = el.dataset.v; if (id in S.prompts) S.prompts[id] = false; S.opened = S.opened.filter((o) => o.id !== id); render(); },
  lumenstatus: (el) => { const a = S.apps.find((x) => x.id === "lumen"); a.status = el.dataset.v; a.timeline.push(["Dec 4", `Marked ${el.dataset.v.toLowerCase()}`]); S.prompts.lumen = false; if (el.dataset.v !== "Rejected") S.week.replies++; if (el.dataset.v === "Interview") S.week.interviews++; render(); },
  markapplied: (el) => { const id = el.dataset.v, j = jobById(id), o0 = S.opened.find((x) => x.id === id); const co = j ? j.company : o0?.company, ti = j ? j.title : o0?.title || "Product Designer"; ui.modal = { type: "confirm", title: "Mark this job as applied?", body: `We’ll save the resume you used (${co} – ${ti} – ${tailorInfo().state === "done" && (!S.tailor.job || S.tailor.job === id) && S.applyWith === "tailored" ? "tailored" : "original"}) and start counting days. Day 0 is today.`, ok: "Mark applied", act: "confirmmark", id }; render(); },
  confirmmark: (el) => { ui.modal = null; const id = el.dataset.id || el.dataset.v; const o = S.opened.find((x) => x.id === id); const co = o ? o.company : "Northstar Studio"; S.apps.unshift({ id: id + "-app", mono: co.slice(0, 2).toUpperCase(), title: o ? o.title : "Product Designer", company: co, day: 0, status: "Waiting", resume: tailorInfo().state === "done" && (!S.tailor.job || S.tailor.job === id) && S.applyWith === "tailored" ? `Tailored · ${tailorInfo().ch.length} changes` : "Original", timeline: [[stamp(), "Applied"]], messages: [] }); if (real()) { Object.assign(S.apps[0], { appliedAt: S.apps[0].timeline[0][0], owner: meId }); appSync.save(S.apps[0]); } S.jobState[id] = "applied"; if (id in S.prompts) S.prompts[id] = false; S.opened = S.opened.filter((x) => x.id !== id); toast(`${co} added to Applied.`); },
  followup: (el) => { const a = S.apps.find((x) => x.id === el.dataset.id); ui.modal = { type: "followup", id: a.id, text: `Hi there,\n\nI applied for the ${a.title} role at ${a.company} and wanted to follow up. I’d love to hear about the team’s priorities and any next steps.\n\nThanks,${signoff()}` }; render(); },
  fudraft: (el) => { ui.modal.text = el.value; },
  fusend: () => { if (real()) return; const a = S.apps.find((x) => x.id === ui.modal.id); a.messages.push(["Dec 4", `To ${a.company} recruiter`, ui.modal.text.replace(/\n+/g, " ")]); a.timeline.push(["Dec 4", "Sample follow-up (nothing was sent)"]); S.prompts[a.id] = false; ui.modal = null; toast("Sample only: nothing was sent."); },
  // A signed-in account says it sent the follow-up itself; nothing went out from SeekFolio.
  fusent: () => { const a = S.apps.find((x) => x.id === ui.modal.id); a.timeline.push([stamp(), "You said you sent a follow-up"]); appChanged(a); S.prompts[a.id] = false; ui.modal = null; toast("Noted: you sent a follow-up."); },
  fucopy: () => copyText(ui.modal.text, "Copied. Send it from your own email."),
  snooze: (el) => { S.snoozed[el.dataset.id] = true; toast("Snoozed for 3 days."); },
  letgo: (el) => { const a = S.apps.find((x) => x.id === el.dataset.id); a.status = "No reply"; if (real()) { a.timeline.push([stamp(), "Status changed to No reply"]); appSync.save(a); } toast("Moved to No reply."); },
  openapp: (el) => go("app/" + el.dataset.v),
  appstatus: (el) => { const a = S.apps.find((x) => x.id === route()[1]); a.status = el.value; a.timeline.push([stamp(), `Status changed to ${el.value}`]); appChanged(a); render(); },
  appdelask: (el) => { const a = S.apps.find((x) => x.id === el.dataset.id); if (!a) return; ui.modal = { type: "confirm", title: "Remove this application?", body: `${a.company} – ${a.title} and its timeline are removed from Applied and from your account. It can’t be undone.`, ok: "Remove", act: "appdelete", id: a.id }; render(); },
  appdelete: (el) => { ui.modal = null; const i = S.apps.findIndex((x) => x.id === el.dataset.id); if (i < 0) return render(); const [a] = S.apps.splice(i, 1); if (S.jobState[jobIdOfApp(a)] === "applied") delete S.jobState[jobIdOfApp(a)]; if (real()) appSync.remove(a, i); go("applied"); toast(`${a.company} removed from Applied.`); },
  /* tailor */
  // "Add to my original resume too": the stored resume and the profile get the skill, the same way Fit rules adds one.
  skillresume: (el) => {
    const v = el.dataset.v; if (!ownLines()) return;
    if (!S.onb.skills.some((k) => k.toLowerCase() === v.toLowerCase())) { S.onb.skills.push(v); sync.pushProfile(S); }
    addSkillToResume(v);
  },
  skillhave: (el) => { S.tailor.skills[el.dataset.v] = "have"; render(); }, skillno: (el) => { S.tailor.skills[el.dataset.v] = "no"; render(); },
  undoskill: (el) => { delete S.tailor.skills[el.dataset.v]; D.CHANGES.filter((c) => c.requires === el.dataset.v).forEach((c) => delete S.tailor.status[c.id]); render(); },
  accept: (el) => { S.tailor.status[el.dataset.id] = "accepted"; render(); }, reject: (el) => { S.tailor.status[el.dataset.id] = "rejected"; render(); },
  undochg: (el) => { delete S.tailor.status[el.dataset.id]; render(); },
  startedit: (el) => { S.tailor.editing = el.dataset.id; render(); }, canceledit: () => { S.tailor.editing = null; render(); },
  editdraft: (el) => { S.tailor.edits[el.dataset.id] = el.value; },
  saveedit: (el) => { S.tailor.status[el.dataset.id] = "edited"; S.tailor.editing = null; render(); },
  askai: () => toast("AI edits aren’t available yet. Edit the text yourself: your own wording always wins."),
  hlchanges: () => { S.tailor.hl = !S.tailor.hl; render(); },
  lineedit: (el) => { S.tailor.lineEdits[el.dataset.i] = (el.dataset.pre || "") + el.textContent; save(); }, // a bullet keeps its marker
  dlresume: () => download(resumeName() + ".doc", `<html><head><meta charset="utf-8"><style>${RESUME_DOC_CSS}</style></head><body>${resumeHtml()}</body></html>`),
  pdfresume: () => printDoc(resumeName(), resumeHtml(), RESUME_DOC_CSS),
  /* cover */
  cover: (el) => { const [k, v] = el.dataset.v.split("|"); S.cover[k] = v; S.cover.edits = {}; S.cover.approved = false; render(); },
  coverhl: (el) => { S.cover.hl[el.dataset.v] = !S.cover.hl[el.dataset.v]; S.cover.edits = {}; S.cover.approved = false; render(); },
  coveredit: (el) => { S.cover.edits[el.dataset.k] = el.textContent; save(); },
  approveletter: () => { S.cover.approved = !S.cover.approved; render(); },
  copyletter: () => { navigator.clipboard?.writeText(Object.values(coverText()).join("\n\n")); toast("Letter copied."); },
  dlletter: () => download(real() ? "Cover_letter.doc" : "Cover_letter_Ritika_Jossan.doc", `<html><body>${Object.values(coverText()).map((l) => `<p>${esc(l)}</p>`).join("")}</body></html>`),
  pdfletter: () => printDoc(real() ? "Cover letter" : "Cover letter – Ritika Jossan", letterHtml()),
  /* profile */
  toggleask: () => { S.prefs.askApply = !S.prefs.askApply; render(); },
  dellink: (el) => { S.links.splice(+el.dataset.v, 1); render(); },
  addlink: () => { if (!S.addingLink && S.links.length >= 3) return toast("You can keep up to 3 work links."); S.addingLink = !S.addingLink; A._lk = {}; render(); },
  lklabel: (el) => { (A._lk ||= {}).label = el.value; }, lkurl: (el) => { (A._lk ||= {}).url = el.value; },
  savelink: () => { const l = A._lk || {}; if (!l.label || !l.url) return toast("Add a label and a URL."); S.links.push({ label: l.label, url: l.url, note: "", def: false }); S.addingLink = false; render(); },
};

const sync = createSync({ api, session, devEmail: DEV_EMAIL });
const jobIdOfApp = (a) => String(a.id).replace(/-app$/, "");
// A failed removal puts the application back where it was (applications.js says why).
const appSync = createAppSync({ api, toast: (m) => toast(m), changed: () => save(), restore: (a, i) => { if (!S.apps.some((x) => x.id === a.id)) S.apps.splice(Math.min(i, S.apps.length), 0, a); S.jobState[jobIdOfApp(a)] ||= "applied"; } });
let meId = null; // the signed-in account's id, so an application sent from here is known to be its own
const account = createAccount({ esc, btn, check, resumePick, sync, render: () => render(), toast, download, S: () => S, ui: () => ui, navigate: (u) => location.assign(u) });
const live = createLive({ paged: () => sync.real(), saveSearch: () => account.saveSearchButton(), resumeBar: liveResume, way: liveWay, ava, S: () => S, ui: () => ui, render: () => render(), esc, btn, mono, select, fitFields, toast, go, visaOn, setUndo: (fn) => { A._undo = fn; } });
Object.assign(A, live.actions, account.actions);

const assistant = createAssistant({
  esc, go, name: () => S.onb.profile.name.split(" ")[0] || "there",
  data: () => {
    const all = live.newest(Infinity);
    const todo = [S.prompts.lumen && "Heard back from Lumen Health?", S.prompts.fernway && "Follow up with Fernway", ...S.opened.map((o) => `Did you apply to ${o.company}?`)].filter(Boolean);
    const statuses = D.STATUSES.map((s) => [s, S.apps.filter((a) => a.status === s).length]).filter(([, n]) => n).map(([s, n]) => `${n} ${s.toLowerCase()}`).join(", ") || "none yet";
    const best = live.top(6).rows.map((r) => r.j), seen = new Set();
    const known = live.top(30).rows.map((r) => r.j).filter((j) => !seen.has(j.company) && seen.add(j.company)).map((j) => ({ j, n: liveWay(j).know.length })).filter((k) => k.n).slice(0, 4);
    return { all, best, known, todo, statuses, recent: live.recent(24), companies: BOARDS.map((b) => b[2]), loading: live.loadState() !== "ready" };
  },
});

document.addEventListener("click", (e) => {
  const el = e.target.closest("[data-a]"); if (!el) { if (S.openFilter) { S.openFilter = null; render(); } return; }
  if (el.hasAttribute("data-change") || el.hasAttribute("data-input")) return;
  if (el.classList.contains("scrim") && e.target.closest("[data-stop]")) return;
  A[el.dataset.a]?.(el, e);
});
document.addEventListener("change", (e) => { const el = e.target.closest("[data-change]"); if (el) A[el.dataset.a]?.(el, e); });
document.addEventListener("input", (e) => { const el = e.target.closest("[data-input]"); if (el) A[el.dataset.a]?.(el, e); });
document.addEventListener("dragover", (e) => { if (e.target.closest("[data-drop]")) e.preventDefault(); });
document.addEventListener("drop", (e) => { const z = e.target.closest("[data-drop]"); if (z) { e.preventDefault(); readResume(e.dataTransfer.files[0]); } });
// Dropdowns close on an outside click or Escape, and move with the arrow keys.
document.addEventListener("click", (e) => { if (ui.dd && e.target.isConnected && !e.target.closest(".dd")) { ui.dd = null; render(); } });
document.addEventListener("keydown", (e) => {
  const dd = e.target.closest?.(".dd"); if (!dd) return;
  if (e.key === "Escape" && ui.dd) { e.preventDefault(); const key = ui.dd; ui.dd = null; render(); document.querySelector(`[data-a="ddtoggle"][data-v="${key}"]`)?.focus(); return; }
  if (e.target.matches?.('[role="combobox"]')) {
    // Searchable dropdown: focus stays in the text box, the arrows move the highlighted option, Enter picks it.
    if (e.key === "Enter") { e.preventDefault(); dd.querySelector('.dd-opt[data-active="true"]')?.click(); return; }
    if (e.key !== "ArrowDown" && e.key !== "ArrowUp") return;
    e.preventDefault();
    const n = dd.querySelectorAll('.dd-opt[role="option"]').length; if (!n) return;
    ui.ddi = ((ui.ddi || 0) + (e.key === "ArrowDown" ? 1 : -1) + n) % n; render(); focusCombo(); return;
  }
  if (e.key !== "ArrowDown" && e.key !== "ArrowUp") return;
  e.preventDefault();
  if (!ui.dd) return A.ddtoggle(e.target);
  const opts = [...dd.querySelectorAll(".dd-opt")], i = opts.indexOf(e.target);
  opts[(i + (e.key === "ArrowDown" ? 1 : -1) + opts.length) % opts.length]?.focus();
});
document.addEventListener("keydown", (e) => { if (e.key === "Escape" && ui.tour != null && !ui.modal && !ui.sheet && !ui.dd && route()[0] === "profile") { e.preventDefault(); tourClose(); } });
document.addEventListener("keydown", (e) => { if (e.key === "Enter" && e.target.matches?.('[data-a="fitnewskill"]')) { e.preventDefault(); A.fitskilladd(); } });
document.addEventListener("keydown", (e) => { if (e.key === "Escape" && (ui.modal || ui.sheet)) { ui.modal = null; ui.sheet = null; render(); } });
window.addEventListener("hashchange", () => { window.scrollTo(0, 0); S.openFilter = null; if (route()[0] !== "profile") ui.tour = null; if (!location.hash.startsWith("#/message")) { /* keep sheet only when returning to the job */ } render(); });
if (!location.hash) location.hash = "#/today";
// Who is signed in and whether their rules are confirmed; an account that is not is sent to onboarding. Rules the
// server holds are shown here, so a new browser does not start from the defaults and then overwrite them.
// The first paint waits for this answer, so a real account never flashes the sample person.
// The free server sleeps when unused, so say why the page is still empty after a few seconds.
// On the demo, a browser that has not signed in here gets the sign-in page at once: it is a static page, while
// asking the server who this is can take a minute or two when it is asleep.
const SIGNED_IN_HINT = "seekfolio-signed-in";
const hint = (value) => { try { if (value === undefined) return localStorage.getItem(SIGNED_IN_HINT); if (value) localStorage.setItem(SIGNED_IN_HINT, "1"); else localStorage.removeItem(SIGNED_IN_HINT); } catch { /* no storage: ask the server */ } return null; };
const straightToSignIn = isDemo() && !location.search && !hint();
if (straightToSignIn) location.replace("/login.html");
const wakingTimer = straightToSignIn ? undefined : setTimeout(() => { document.getElementById("app").innerHTML = `<p class="t-body-15 muted" role="status" style="padding:32px">Waking up the server. This can take up to two minutes.</p>`; }, 5000);
(straightToSignIn ? new Promise(() => {}) : sync.init()).then(async (saved) => {
  clearTimeout(wakingTimer);
  if (sync.down()) return; // session.js is already on its way to the sign-in page, which says what is wrong
  // Signed out (a 401): go to sign-in without drawing the sample person first. The answer is cached.
  if (sync.status() === "exempt" && (await session.load()) === null) { hint(false); session.onSignedOut(); return; }
  signInKnown = true;
  if (sync.real()) hint(true);
  await sync.recordPendingTerms();
  if (location.search === "?app") history.replaceState(null, "", location.pathname + location.hash);
  if (sync.real()) blankSamples(); else restoreSamples();
  if (saved) { applyRules(S, saved); sync.adopt(S); }
  // The server's profile and resume replace this browser's; they were just read, so nothing is pushed back (except, once, an
  // old resume whose line breaks tidyStoredResume() repairs).
  if (sync.real()) { applySaved(S, sync.saved()); ui.fromServer = !!S.onb.resumeLines; tidyStoredResume(); }
  // The account's applications replace this browser's; this browser's that the account lacks are sent once.
  if (sync.real()) {
    meId = (await session.load().catch(() => null))?.id ?? null;
    S.apps = appSync.load(S.apps, sync.applications(), { userId: meId, lookup: (id) => live.find(id) });
  }
  render();
});
