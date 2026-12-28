// Shared by login-page.test.mjs and login-dev.test.mjs: opens the real login.html and runs the real
// login.js against a scripted fake server. jsdom does not run <script type="module">, so the page
// globals (document, location, fetch) are handed to login.js here and it is imported fresh each time.
import { readFileSync } from "node:fs";
import { JSDOM } from "jsdom";

export const SITE = new URL("../seekfolio-site/", import.meta.url);
export const read = (f) => readFileSync(new URL(f, SITE), "utf8");
export const LOGIN_HTML = read("login.html");
const { session } = await import("../seekfolio-site/session.js");

export const json = (status, body, headers = {}) =>
  ({ ok: status >= 200 && status < 300, status, headers: new Headers(headers), json: async () => body });

let n = 0;
// Opens the login page. `server(path, init)` answers every fetch; returns the page handles. The visitor has ticked
// both consent boxes unless `ticked: false` (sign-in does nothing until they are ticked: tools/consent-ui.test.mjs).
export async function openPage({ search = "", hostname = "localhost", ticked = true, server = () => json(401, { error: "unauthenticated" }) } = {}) {
  const dom = new JSDOM(LOGIN_HTML, { url: "http://localhost:8080/login.html" + search });
  const calls = [], nav = [];
  globalThis.document = dom.window.document;
  globalThis.window = dom.window;
  globalThis.matchMedia = () => ({ matches: true, addEventListener() {} }); // reduced motion: no animation
  globalThis.location = {
    search, hostname, pathname: "/login.html",
    replace: (u) => nav.push(["replace", u]), assign: (u) => nav.push(["assign", u]),
  };
  globalThis.fetch = async (path, init = {}) => { calls.push({ path, init }); return server(path, init); };
  session.reset();
  await import(`../seekfolio-site/login.js?run=${++n}`);
  await new Promise((r) => setTimeout(r, 10)); // let init() reach session.load()
  const doc = dom.window.document;
  const tick = (age, terms) => {
    for (const [id, on] of [["age-ok", age], ["terms-ok", terms]]) {
      doc.getElementById(id).checked = on;
      doc.getElementById(id).dispatchEvent(new dom.window.Event("change", { bubbles: true }));
    }
  };
  if (ticked) tick(true, true);
  return {
    doc, calls, nav, tick,
    status: () => doc.getElementById("auth-status"),
    async submit(email) {
      doc.getElementById("email").value = email;
      doc.getElementById("email-form").dispatchEvent(new dom.window.Event("submit", { cancelable: true, bubbles: true }));
      await new Promise((r) => setTimeout(r, 10));
    },
    async clickGoogle() {
      doc.getElementById("google-btn").dispatchEvent(new dom.window.MouseEvent("click", { cancelable: true, bubbles: true }));
      await new Promise((r) => setTimeout(r, 10));
    },
  };
}

