// Who is signed in, and the one-time copy of this browser's old saved state into the account.
// No markup here: a sign-out calls a handler that the login page (a later task) will set.

const LEGACY_KEY = "seekfolio-prototype-v2"; // app.js's localStorage key for the whole prototype state
const doneKey = (userId) => `seekfolio-import-done:${userId}`;

export function createSession({ storage = globalThis.localStorage, onSignedOut = () => {}, onApiUnavailable = () => {} } = {}) {
  let api = null, me, signedOutFired = false, handler = onSignedOut;
  let unavailableFired = false, unavailableHandler = onApiUnavailable;

  const reset = () => { me = undefined; };

  async function load() {
    if (me === undefined) {
      try { me = await api.get("/api/me", { quiet: true }); }
      catch (e) { if (e.status === 401) me = null; else throw e; }
    }
    return me;
  }

  async function csrf() {
    const m = await load();
    if (!m) { reset(); const e = new Error("401"); e.status = 401; throw e; }
    return m.csrf;
  }

  // Runs once per page load, however many calls come back 401.
  function signedOut() {
    if (signedOutFired) return;
    signedOutFired = true; me = null;
    handler();
  }

  // The API itself is down (5xx, or no answer at all) rather than the visitor being signed out. Also once per
  // page load. `me` is deliberately left alone: nothing is known about the account, so a later check can retry.
  function apiUnavailable() {
    if (unavailableFired) return;
    unavailableFired = true;
    unavailableHandler();
  }

  // What the account endpoints accept (StateValidator): strings of at most 2,000 characters and no NUL,
  // field names of at most 100, job ids of letters, digits, "_" and "-" (1 to 100), a status of letters,
  // spaces, "_" and "-" starting with a letter (at most 40), at most 500 saved jobs and 500 applications.
  // Old data that does not fit is trimmed or left out here; the server's rules stay as they are.
  const JOB_ID = /^[A-Za-z0-9_-]{1,100}$/, STATUS = /^[A-Za-z][A-Za-z _-]{0,39}$/, MAX_ITEMS = 500;
  const text = (v, max = 2000) => (typeof v === "string" ? v.replaceAll("\u0000", "").slice(0, max) : undefined);
  const clean = (v, depth = 0) => {
    if (typeof v === "string") return text(v);
    if (Array.isArray(v)) return depth < 6 ? v.map((x) => clean(x, depth + 1)) : [];
    if (v && typeof v === "object") return depth < 6 ? Object.fromEntries(Object.entries(v).map(([k, x]) => [text(k, 100), clean(x, depth + 1)])) : {};
    return typeof v === "number" || typeof v === "boolean" || v === null ? v : undefined;
  };

  // The fields of the old state, shaped for the /api/me/state endpoints.
  function legacyState() {
    let S;
    try { S = JSON.parse(storage.getItem(LEGACY_KEY) || "null"); } catch { S = null; }
    if (!S || typeof S !== "object") return null;
    const p = S.onb?.profile || {};
    const profile = { name: text(p.name), title: text(p.title), years: typeof p.years === "number" ? p.years : text(p.years), email: text(p.email), site: text(p.site), location: text(p.loc) };
    if (Array.isArray(S.onb?.skills)) profile.skills = S.onb.skills.map((k) => text(k)).filter((k) => k !== undefined).slice(0, 200);
    const fitRules = clean({ titles: S.titles, level: S.level, exp: S.exp, loc: S.loc, country: S.country, region: S.region, city: S.city, salary: S.salary, auth: S.auth, h1b: S.h1b, skills: S.skills, moreRules: S.moreRules });
    const states = S.jobState || {};
    const saved = Object.keys(S.liveSaved || {});
    for (const [id, v] of Object.entries(states)) if (v === "saved" && !saved.includes(id)) saved.push(id);
    // Jobs on the page's Applied list are not copied here: applications.js keeps those on the account, with
    // their details, so copying them again would make a second one.
    const listed = new Set((Array.isArray(S.apps) ? S.apps : []).map((a) => String(a?.id).replace(/-app$/, "")));
    const applications = [
      ...Object.entries(states).filter(([id, v]) => typeof v === "string" && !["saved", "hidden", "new"].includes(v) && !listed.has(id)).map(([jobId, status]) => ({ jobId, status })),
      ...(S.opened || []).filter((o) => o && o.id).map((o) => ({ jobId: o.id, status: "opened" })),
    ];
    const seen = new Set();
    return {
      profile, fitRules,
      saved: saved.filter((id) => JOB_ID.test(id)),
      applications: applications.filter((a) => JOB_ID.test(a.jobId) && STATUS.test(a.status) && !seen.has(a.jobId) && seen.add(a.jobId)),
    };
  }

  // Sign-out: this browser keeps no one's onboarding profile or resume. Only those fields go; saved jobs and the
  // rest stay, because the copy offer above reads them.
  function clearOnboarding() {
    let S;
    try { S = JSON.parse(storage.getItem(LEGACY_KEY) || "null"); } catch { return; }
    if (!S || typeof S !== "object" || !S.onb || typeof S.onb !== "object") return;
    S.onb = { ...S.onb, file: false, resumeLines: null, profile: { name: "", title: "", loc: "", years: "", site: "", email: "" }, skills: [] };
    try { storage.setItem(LEGACY_KEY, JSON.stringify(S)); } catch { /* storage full or off: nothing more to remove */ }
  }

  // Whether there is something to offer: saved jobs or applications that were not copied yet. The profile and the
  // fit rules alone do not count, because an untouched browser holds the sample ones.
  async function hasLocalState() {
    const data = legacyState();
    if (!data || !(data.saved.length || data.applications.length)) return false;
    let m;
    try { m = await load(); } catch { return false; }
    return !!m && !storage.getItem(doneKey(m.id));
  }

  // One saved job or application the server refuses (bad id, limit, a job it does not know) is skipped and counted;
  // anything else (signed out, server down) stops the copy so it can be tried again.
  async function each(items, send) {
    let sent = 0, skipped = 0;
    for (const item of items.slice(0, MAX_ITEMS)) {
      try { await send(item); sent++; }
      catch (e) { if (![400, 404, 409].includes(e.status)) throw e; skipped++; }
    }
    return { sent, skipped: skipped + Math.max(0, items.length - MAX_ITEMS) };
  }

  // `consent` is whatever the page uses to ask the user; nothing is sent unless it resolves true.
  async function importLocalState(consent) {
    const m = await load();
    if (!m) return { status: "signed-out" };
    if (storage.getItem(doneKey(m.id))) return { status: "already" };
    const data = legacyState();
    if (!data) return { status: "nothing" };
    if (!(await consent())) return { status: "declined" };
    // A blank local profile (what sign-out leaves) must not replace the one the account already holds.
    const p = data.profile;
    if ([p.name, p.title, p.years, p.email, p.site, p.location].some((v) => v !== undefined && v !== "") || p.skills?.length) {
      await api.send("PUT", "/api/me/state/profile", p);
    }
    await api.send("PUT", "/api/me/state/fit-rules", data.fitRules);
    const saved = await each(data.saved, (id) => api.send("POST", "/api/me/saved/" + encodeURIComponent(id)));
    const apps = await each(data.applications, (a) => api.send("POST", "/api/me/applications", a));
    storage.setItem(doneKey(m.id), new Date().toISOString());
    return { status: "imported", saved: saved.sent, applications: apps.sent, skipped: saved.skipped + apps.skipped };
  }

  return { load, csrf, reset, clearOnboarding, hasLocalState, importLocalState, onSignedOut: signedOut, setSignedOutHandler: (f) => { handler = f; }, onApiUnavailable: apiUnavailable, setApiUnavailableHandler: (f) => { unavailableHandler = f; }, bind: (a) => { api = a; } };
}

export const session = createSession();
