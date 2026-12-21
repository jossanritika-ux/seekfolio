// Who is signed in, and the one-time copy of this browser's old saved state into the account.
// No markup here: a sign-out calls a handler that the login page (a later task) will set.

const LEGACY_KEY = "seekfolio-prototype-v2"; // app.js's localStorage key for the whole prototype state
const doneKey = (userId) => `seekfolio-import-done:${userId}`;

export function createSession({ storage = globalThis.localStorage, onSignedOut = () => {} } = {}) {
  let api = null, me, signedOutFired = false, handler = onSignedOut;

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

  // The fields of the old state, shaped for the /api/me/state endpoints.
  function legacyState() {
    let S;
    try { S = JSON.parse(storage.getItem(LEGACY_KEY) || "null"); } catch { S = null; }
    if (!S || typeof S !== "object") return null;
    const p = S.onb?.profile || {};
    const profile = { name: p.name, title: p.title, years: p.years, email: p.email, site: p.site, location: p.loc, skills: S.onb?.skills };
    const fitRules = { titles: S.titles, level: S.level, exp: S.exp, loc: S.loc, country: S.country, region: S.region, city: S.city, salary: S.salary, auth: S.auth, h1b: S.h1b, skills: S.skills, moreRules: S.moreRules };
    const states = S.jobState || {};
    const saved = Object.keys(S.liveSaved || {});
    for (const [id, v] of Object.entries(states)) if (v === "saved" && !saved.includes(id)) saved.push(id);
    const applications = [
      ...Object.entries(states).filter(([, v]) => v && !["saved", "hidden", "new"].includes(v)).map(([jobId, status]) => ({ jobId, status })),
      ...(S.opened || []).filter((o) => o && o.id).map((o) => ({ jobId: o.id, status: "opened" })),
    ];
    return { profile, fitRules, saved, applications };
  }

  // `consent` is whatever the page uses to ask the user; nothing is sent unless it resolves true.
  async function importLocalState(consent) {
    const m = await load();
    if (!m) return { status: "signed-out" };
    if (storage.getItem(doneKey(m.id))) return { status: "already" };
    const data = legacyState();
    if (!data) return { status: "nothing" };
    if (!(await consent())) return { status: "declined" };
    await api.send("PUT", "/api/me/state/profile", data.profile);
    await api.send("PUT", "/api/me/state/fit-rules", data.fitRules);
    for (const id of data.saved) await api.send("POST", "/api/me/saved/" + encodeURIComponent(id));
    for (const a of data.applications) await api.send("POST", "/api/me/applications", a);
    storage.setItem(doneKey(m.id), new Date().toISOString());
    return { status: "imported" };
  }

  return { load, csrf, reset, importLocalState, onSignedOut: signedOut, setSignedOutHandler: (f) => { handler = f; }, bind: (a) => { api = a; } };
}

export const session = createSession();
