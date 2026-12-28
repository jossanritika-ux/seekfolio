// Keeps a signed-in account's fit rules on the server, and tells the page whether onboarding is still required.
// A real account whose server rules are missing or not confirmed is "needs": the page keeps it in onboarding, and
// nothing is pushed until it finishes (browser defaults are never sent). Once confirmed, every change to the rules
// is pushed after a pause of one second. The local dev user (api.js signs it in) and a signed-out page are "exempt":
// nothing is gated and nothing is pushed. If the server cannot be read the state stays "unknown": no gate, no push.
// No markup here; the page asks `required()` and calls `watch(S)` after each render.

import { POLICY_VERSION, consentOn, termsCurrent, takePendingTerms } from "./consent.js";

// The fit rules the account endpoint stores: the same fields as session.js legacyState().
const FIELDS = ["titles", "level", "exp", "loc", "country", "region", "city", "salary", "auth", "h1b", "skills", "moreRules"];
const RETRY_MS = 5000, MAX_TRIES = 3;

export const fitPayload = (S) => Object.fromEntries(FIELDS.filter((k) => S[k] !== undefined).map((k) => [k, S[k]]));

// Shows saved rules on this page: a field is taken only when it has the same kind of value as the page's own.
export function applyRules(S, saved) {
  for (const k of FIELDS) {
    const v = saved?.[k];
    if (v !== undefined && v !== null && typeof v === typeof S[k] && Array.isArray(v) === Array.isArray(S[k])) S[k] = v;
  }
}

// The profile and resume the server stores (StateValidator): empty strings are dropped so a blank field never fails
// validation, the site's `loc` is the server's `location`, and the resume is at most 400 lines of 2,000 characters
// within the 64 KB body cap. Only text lines are ever sent, never the file.
const MAX_LINES = 400, MAX_LINE = 2000, MAX_RESUME_BYTES = 60 * 1024;
const clip = (v, max = MAX_LINE) => (typeof v === "string" ? v.replaceAll("\u0000", "").trim().slice(0, max) : "");

export function profilePayload(S) {
  const p = S.onb?.profile || {};
  const out = {};
  for (const [from, to] of [["name", "name"], ["title", "title"], ["email", "email"], ["site", "site"], ["loc", "location"]]) {
    const v = clip(p[from]); if (v) out[to] = v;
  }
  const years = typeof p.years === "number" ? p.years : clip(p.years);
  if (years !== "") out.years = years;
  const skills = (Array.isArray(S.onb?.skills) ? S.onb.skills : []).map((k) => clip(k)).filter(Boolean).slice(0, 200);
  if (skills.length) out.skills = skills;
  return out;
}

export function resumePayload(S) {
  const lines = (Array.isArray(S.onb?.resumeLines) ? S.onb.resumeLines : []).map((l) => clip(l)).filter(Boolean).slice(0, MAX_LINES);
  const size = (n) => new TextEncoder().encode(JSON.stringify(lines.slice(0, n))).length;
  while (lines.length > 1 && size(lines.length) > MAX_RESUME_BYTES) lines.pop();
  const fileName = clip(S.onb?.file, 100);
  return lines.length && fileName ? { lines, fileName } : null;
}

// True when the resume would be cut when saved: more than 400 lines, a line over 2,000 characters, or over ~60 KB.
export function resumeCut(S) {
  const raw = (Array.isArray(S.onb?.resumeLines) ? S.onb.resumeLines : []).filter((l) => typeof l === "string" && l.trim());
  const sent = resumePayload(S);
  return !!sent && (sent.lines.length < raw.length || raw.some((l) => l.trim().length > MAX_LINE));
}

// Shows what the server holds on this page: the profile fields and skills, and the resume's lines and file name.
export function applySaved(S, { profile, resume }) {
  if (profile && typeof profile === "object") {
    const text = (v) => (typeof v === "string" || typeof v === "number" ? String(v) : "");
    S.onb.profile = { name: text(profile.name), title: text(profile.title), loc: text(profile.location), years: text(profile.years), site: text(profile.site), email: text(profile.email) };
    S.onb.skills = Array.isArray(profile.skills) ? profile.skills.filter((k) => typeof k === "string") : [];
  }
  if (resume && Array.isArray(resume.lines) && typeof resume.fileName === "string") Object.assign(S.onb, { resumeLines: resume.lines, file: resume.fileName });
  else Object.assign(S.onb, { resumeLines: null, file: false });
}

// A resume read for an account that already has details: only empty fields are filled and new skills are added.
export function mergeFound(S, found, skills) {
  for (const [k, v] of Object.entries(found)) if (!String(S.onb.profile[k] ?? "").trim() && typeof v === "string") S.onb.profile[k] = v;
  const have = new Set(S.onb.skills.map((s) => s.toLowerCase()));
  for (const s of skills) if (!have.has(s.toLowerCase()) && have.add(s.toLowerCase())) S.onb.skills.push(s);
}

export function createSync({ api, session, devEmail, delay = 1000, timers = { set: (f, ms) => setTimeout(f, ms), clear: (t) => clearTimeout(t) } }) {
  let status = "unknown"; // unknown, exempt, needs, confirmed
  let email = null;       // the signed-in account's email, once read (never the dev user's)
  let last = null;        // JSON of the rules the server holds, or was last asked to hold
  let timer = null, tries = 0, pending = null;
  let held = { profile: null, resume: null }; // what the server held when the page loaded
  let apps = [];            // the applications the server held when the page loaded (applications.js shows them)
  let down = false;         // the sign-in check got no answer, or a server error
  let consents = null;      // the consent records the server sent; null when it sent none (an older server)

  // Reads who is signed in and what the server holds. Resolves to the saved rules when they are confirmed (so the
  // page can show them on a new browser), otherwise null.
  async function init() {
    let me;
    try { me = await session.load(); } catch (e) { down = !e?.status || e.status >= 500; return null; }
    if (!me || me.email === devEmail) { status = "exempt"; return null; }
    if (typeof me.email !== "string") return null; // not the account endpoint's answer
    email = me.email;
    let state;
    try { state = await api.get("/api/me/state", { quiet: true }); } catch { return null; }
    if (!state || typeof state !== "object" || !("fitRules" in state)) return null; // not the account endpoint's answer
    held = { profile: state.profile ?? null, resume: state.resume ?? null };
    apps = Array.isArray(state.applications) ? state.applications : [];
    consents = state.consents && typeof state.consents === "object" ? { ...state.consents } : null;
    const rules = state.fitRules;
    if (rules && typeof rules === "object" && rules.confirmed === true) {
      status = "confirmed";
      const { confirmed, version, ...saved } = rules;
      return saved;
    }
    status = "needs";
    return null;
  }

  async function send() {
    timer = null;
    const S = pending;
    try {
      await api.send("PUT", "/api/me/state/fit-rules", { ...fitPayload(S), confirmed: true });
      tries = 0;
    } catch (e) {
      // A refusal (4xx) will not change on a retry; anything else (server down) is tried again a few times.
      if (!(e.status >= 400 && e.status < 500) && ++tries < MAX_TRIES) timer = timers.set(send, RETRY_MS);
    }
  }

  // One debounced writer per stored document, with the same pause and retry rule as the fit rules. `request`
  // runs when the pause ends and returns the body to PUT, or null to DELETE; a burst sends once, the last one.
  function writer(path) {
    let timer = null, tries = 0, request = null;
    async function go(retry = true) {
      timer = null;
      const body = request();
      try {
        if (body === null) await api.send("DELETE", path); else await api.send("PUT", path, body);
        tries = 0;
        return null;
      } catch (e) {
        if (retry && !(e.status >= 400 && e.status < 500) && ++tries < MAX_TRIES) timer = timers.set(go, RETRY_MS);
        return e;
      }
    }
    // `now`: sent at once; resolves to null when the server kept it, or to the error (e.status, e.code). `once`: the
    // caller shows the failure, so it is not tried again.
    return (next, now = false, once = false) => {
      if (status === "exempt" || status === "unknown") return Promise.resolve(null);
      request = next; tries = 0;
      if (timer) timers.clear(timer);
      if (now) return go(!once);
      timer = timers.set(go, delay);
      return undefined;
    };
  }
  const writeProfile = writer("/api/me/state/profile"), writeResume = writer("/api/me/state/resume");

  // The details on the page changed (or were read from a resume): keep them on the account.
  const pushProfile = (S) => writeProfile(() => profilePayload(S));
  // A resume was read in this browser: keep its text lines on the account. Without lines there is nothing to send.
  // With `now` it is sent at once and resolves to null, or to the error (a 403 consent_required: nothing was kept).
  const pushResume = (S, now = false) => (resumePayload(S) ? writeResume(() => resumePayload(S), now, now) : Promise.resolve(null));
  // Sent at once, not after the pause, so signing out right after Delete cannot lose it.
  // The server records the withdrawal of the resume consent with the delete; this page shows the same at once.
  const deleteResume = () => {
    if (consents?.resume_storage) consents.resume_storage = { ...consents.resume_storage, withdrawnAt: new Date().toISOString() };
    writeResume(() => null, true);
  };

  // Records a consent at the current policy version. Throws when the server refuses or cannot be reached.
  async function grant(purpose) {
    await api.send("PUT", `/api/me/state/consent/${purpose}`, { policyVersion: POLICY_VERSION });
    consents = { ...consents, [purpose]: { policyVersion: POLICY_VERSION, grantedAt: new Date().toISOString(), withdrawnAt: null } };
  }

  // Right after sign-in: the boxes ticked on the sign-in page are recorded as the account's agreement to the
  // Terms. If that fails the in-app notice asks again, so nothing is lost.
  async function recordPendingTerms() {
    if (consents === null || (status !== "confirmed" && status !== "needs")) return;
    if (!takePendingTerms() || termsCurrent(consents.terms)) return;
    try { await grant("terms"); } catch { /* the notice asks instead */ }
  }

  // The rules are confirmed (onboarding finished or a rule edited): push them after the pause. A burst of calls
  // sends once, with the latest rules. No-op for an exempt, signed-out or unread account.
  function pushFitRules(S) {
    if (status === "exempt" || status === "unknown") return;
    status = "confirmed"; pending = S; tries = 0; last = JSON.stringify(fitPayload(S));
    if (timer) timers.clear(timer);
    timer = timers.set(send, delay);
  }

  // The page now shows exactly what the server holds (rules read from it): that is not a change to push.
  const adopt = (S) => { last = JSON.stringify(fitPayload(S)); };

  // After each render: a confirmed account's changed rules are pushed; an account still in onboarding is not.
  function watch(S) {
    if (status !== "confirmed") return;
    if (JSON.stringify(fitPayload(S)) !== last) pushFitRules(S);
  }

  return { init, grant, recordPendingTerms, adopt, pushFitRules, pushProfile, pushResume, deleteResume, watch, saved: () => held, applications: () => apps, down: () => down, required: () => status === "needs", status: () => status,
    // A signed-in account that is not the dev user: the page shows its own (empty) data, never the sample person.
    real: () => email !== null && status !== "exempt", email: () => email,
    // Consents. Everything here is false or null when the server did not send them, so an older server gates nothing.
    consentKnown: () => consents !== null,
    consent: (purpose) => consents?.[purpose] ?? null,
    hasConsent: (purpose) => consentOn(consents?.[purpose]),
    needsTerms: () => consents !== null && (status === "confirmed" || status === "needs") && !termsCurrent(consents.terms) };
}
