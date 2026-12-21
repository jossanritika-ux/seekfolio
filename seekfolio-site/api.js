// The one place the page talks to the SeekFolio API. Same-origin only: the session cookie goes with every call,
// writes carry the CSRF value from GET /api/me, and a 401 means "not signed in" (see session.js).
import { session } from "./session.js";
import { installSignedOutRedirect } from "./signed-out.js";

export const DEV_EMAIL = "dev@seekfolio.local";

export function createApi({ fetchImpl = (...a) => fetch(...a), session, timeoutMs = 20000 } = {}) {
  let devTried = null; // one dev sign-in attempt per page load; later 401s wait for the same attempt

  async function once(method, path, body, csrf) {
    const ctl = new AbortController(), t = setTimeout(() => ctl.abort(), timeoutMs);
    const headers = {};
    if (body !== undefined) headers["Content-Type"] = "application/json";
    if (csrf) headers["X-SeekFolio-CSRF"] = csrf;
    try {
      return await fetchImpl(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), signal: ctl.signal, credentials: "same-origin", referrerPolicy: "no-referrer" });
    } finally { clearTimeout(t); }
  }

  // Local development only: the server has this endpoint only when it runs with the dev sign-in switch on.
  // Production answers 404, so nothing happens there and the page stays signed out.
  function devSignIn() {
    devTried ||= once("POST", "/api/auth/dev", { email: DEV_EMAIL })
      .then((r) => r.status === 200 || r.status === 204, () => false);
    return devTried;
  }

  async function request(method, path, body, { quiet = false } = {}) {
    const write = method !== "GET";
    let r = await once(method, path, body, write ? await session.csrf() : null);
    if (r.status === 401 && !path.startsWith("/api/auth/")) {
      if (await devSignIn()) { session.reset(); r = await once(method, path, body, write ? await session.csrf() : null); }
      if (r.status === 401 && !quiet) session.onSignedOut();
    }
    if (!r.ok) {
      const e = new Error(String(r.status)); e.status = r.status;
      try { e.code = (await r.json())?.error; } catch { /* no body, or not JSON: the status says enough */ } // e.g. "limit_reached"
      throw e;
    }
    return r.status === 204 ? null : await r.json();
  }

  return {
    get: (path, opts) => request("GET", path, undefined, opts),
    send: (method, path, body, opts) => request(method, path, body, opts),
  };
}

export const api = createApi({ session });
session.bind(api);
installSignedOutRedirect(session);
