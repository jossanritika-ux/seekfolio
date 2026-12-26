// Keeps a signed-in account's fit rules on the server, and tells the page whether onboarding is still required.
// A real account whose server rules are missing or not confirmed is "needs": the page keeps it in onboarding, and
// nothing is pushed until it finishes (browser defaults are never sent). Once confirmed, every change to the rules
// is pushed after a pause of one second. The local dev user (api.js signs it in) and a signed-out page are "exempt":
// nothing is gated and nothing is pushed. If the server cannot be read the state stays "unknown": no gate, no push.
// No markup here; the page asks `required()` and calls `watch(S)` after each render.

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

export function createSync({ api, session, devEmail, delay = 1000, timers = { set: (f, ms) => setTimeout(f, ms), clear: (t) => clearTimeout(t) } }) {
  let status = "unknown"; // unknown, exempt, needs, confirmed
  let email = null;       // the signed-in account's email, once read (never the dev user's)
  let last = null;        // JSON of the rules the server holds, or was last asked to hold
  let timer = null, tries = 0, pending = null;
  let down = false;         // the sign-in check got no answer, or a server error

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

  return { init, adopt, pushFitRules, watch, down: () => down, required: () => status === "needs", status: () => status,
    // A signed-in account that is not the dev user: the page shows its own (empty) data, never the sample person.
    real: () => email !== null && status !== "exempt", email: () => email };
}
