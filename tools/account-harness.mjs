// Shared by account-settings.test.mjs and account-banner.test.mjs: loads the real app.js in jsdom against a
// scripted fake server (accounts Task 12). Import this file first: it must set the page globals (and seed
// localStorage) before app.js is imported, and app.js can only be imported once per process.
import { JSDOM } from "jsdom";

export const json = (status, body, headers = {}) =>
  ({ ok: status >= 200 && status < 300, status, headers: new Headers(headers), json: async () => body });

export const ME = { id: "u1", email: "ann+<b>x</b>@example.com", alertFrequency: "DAILY", csrf: "tok-1" };
export const JOBS = [
  { id: "a1", title: "Product Designer", company: "Figma", location: "Remote", workplace: "Remote", country: "US", posted: "2026-12-19", url: "https://example.com/a1", salary: null, signals: { yearsRequired: null, skills: [], sponsorship: null } },
];

// `server.handle(path, init)` answers every fetch; tests replace it. `calls` logs every request.
export const server = { handle: null };
export const calls = [], nav = [], blobs = [], downloads = [];

export function openApp({ legacy = null, url = "http://localhost:8080/" } = {}) {
  const dom = new JSDOM(`<!doctype html><html><body><div id="app"></div></body></html>`, { url, pretendToBeVisual: true });
  const { window } = dom;
  if (legacy) window.localStorage.setItem("seekfolio-prototype-v2", JSON.stringify(legacy));
  for (const k of ["window", "document", "localStorage", "navigator", "DOMParser", "HTMLElement"]) {
    Object.defineProperty(globalThis, k, { value: window[k], configurable: true, writable: true });
  }
  // The page's `location`, with navigation recorded instead of attempted (jsdom cannot navigate).
  const real = window.location;
  const loc = {
    get hash() { return real.hash; }, set hash(v) { real.hash = v; },
    get search() { return real.search; }, get pathname() { return real.pathname; }, get hostname() { return real.hostname; },
    assign: (u) => nav.push(["assign", u]), replace: (u) => nav.push(["replace", u]),
  };
  Object.defineProperty(globalThis, "location", { value: loc, configurable: true, writable: true });
  globalThis.matchMedia = window.matchMedia = () => ({ matches: true, addEventListener() {}, addListener() {} });
  globalThis.requestAnimationFrame = () => 0;
  window.scrollTo = () => {};
  window.HTMLElement.prototype.scrollIntoView = () => {};
  URL.createObjectURL = (blob) => { blobs.push(blob); return "blob:fake"; };
  URL.revokeObjectURL = () => {};
  window.HTMLAnchorElement.prototype.click = function () { downloads.push({ name: this.download, href: this.href }); };
  globalThis.fetch = window.fetch = async (path, init = {}) => {
    calls.push({ path: String(path), method: init.method || "GET", headers: init.headers || {}, body: init.body });
    return server.handle(String(path), init);
  };
  return window;
}

export const tick = (ms = 15) => new Promise((r) => setTimeout(r, ms));
export const settle = async () => { for (let i = 0; i < 4; i++) await tick(); };
export const $ = (s) => document.querySelector(s);
export const $$ = (s) => [...document.querySelectorAll(s)];
export const click = async (el) => { el.click(); await settle(); };
export const sent = (method, path) => calls.filter((c) => c.method === method && c.path === path);
export const reset = () => { calls.length = 0; nav.length = 0; blobs.length = 0; downloads.length = 0; };

// A well-behaved server; tests override single answers through `overrides` (path -> response or function).
export function standardServer(overrides = {}, state = { searches: [] }) {
  return async (path, init = {}) => {
    const method = init.method || "GET", key = `${method} ${path}`;
    const o = overrides[key];
    if (o) return typeof o === "function" ? o(init, state) : o;
    if (key === "GET /api/jobs") return json(200, { jobs: JOBS, failedSources: [], fetchedAt: null });
    if (key === "GET /api/me") return json(200, ME);
    if (key === "GET /api/me/searches") return json(200, state.searches);
    if (key === "PUT /api/me/alerts") return json(200, { frequency: JSON.parse(init.body).frequency });
    if (key === "POST /api/me/searches") { const b = JSON.parse(init.body); const s = { id: "11111111-1111-4111-8111-111111111111", name: b.name, filters: b.filters, createdAt: "2026-12-20T00:00:00Z" }; state.searches.push(s); return json(201, s); }
    if (method === "DELETE" && path.startsWith("/api/me/searches/")) { state.searches = state.searches.filter((s) => s.id !== path.split("/").pop()); return json(204, null); }
    if (key === "GET /api/me/export") return json(200, { profile: { name: "A" }, searches: state.searches, account: { email: ME.email } });
    if (method === "PUT" && path.startsWith("/api/me/state/")) return json(200, JSON.parse(init.body));
    if (method === "POST" && path.startsWith("/api/me/saved/")) return json(204, null);
    if (key === "POST /api/me/applications") return json(201, { id: "a" });
    if (key === "DELETE /api/me" || key === "POST /api/auth/logout") return json(204, null);
    return json(404, { error: "not_found" });
  };
}
