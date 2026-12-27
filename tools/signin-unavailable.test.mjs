// Tests for the sign-in-unavailable notice: when GET /api/me answers 5xx or does not answer at all, the login
// page says sign-in is unavailable and turns the two sign-in controls off, instead of looking broken. A 401 is
// the ordinary signed-out visitor and must be untouched. The notice names no cause: from the frontend an
// exhausted free-tier quota, an outage and a restart are indistinguishable.
// Run with: node --test tools/signin-unavailable.test.mjs   (needs `npm ci --ignore-scripts` in tools/ first)
import { test } from "node:test";
import assert from "node:assert/strict";
import { json, openPage } from "./login-harness.mjs";

const { UNAVAILABLE_FLAG, installSignedOutRedirect } = await import("../seekfolio-site/signed-out.js");

// The owner's wording, approved 2026-12-25. Kept here in full so a reword cannot pass unnoticed.
const NOTICE = "Sign-in is unavailable right now. Please try again later — your saved jobs and applications are safe.";

const controls = (p) => ({ google: p.doc.getElementById("google-btn"), email: p.doc.getElementById("email-btn") });
const offFor = (status) => (path) => (path === "/api/me" ? json(status, { error: "boom" }) : json(401, {}));
const noAnswer = (path) => { if (path === "/api/me") throw new TypeError("network"); return json(401, {}); };

test("a 5xx from /api/me shows the notice and turns both sign-in controls off", async () => {
  const p = await openPage({ server: offFor(503) });
  assert.equal(p.status().textContent, NOTICE);
  assert.equal(p.status().hidden, false);
  const { google, email } = controls(p);
  assert.equal(email.disabled, true);
  assert.equal(google.getAttribute("aria-disabled"), "true");
  assert.equal(google.classList.contains("disabled"), true);
  assert.equal(p.nav.length, 0, "nothing navigates: the visitor stays on the page that works");
  // The frontend cannot tell an exhausted quota from an outage or a restart, so it may not name a cause.
  assert.doesNotMatch(p.status().textContent, /quota|hosting|limit|month/i);
});

test("the dead controls do nothing: no sign-in request is sent while the notice is showing", async () => {
  const p = await openPage({ server: offFor(500) });
  await p.submit("a@example.com");
  await p.clickGoogle();
  assert.equal(p.calls.filter((c) => c.path.startsWith("/api/auth/")).length, 0);
  assert.equal(p.nav.length, 0);
  assert.equal(p.status().textContent, NOTICE, "the notice is not replaced by a form message");
});

test("no answer at all from /api/me shows the same notice and the same dead controls", async () => {
  const p = await openPage({ server: noAnswer });
  assert.equal(p.status().textContent, NOTICE);
  const { google, email } = controls(p);
  assert.equal(email.disabled, true);
  assert.equal(google.getAttribute("aria-disabled"), "true");
});

test("a 401 keeps today's signed-out page: no notice, both controls live", async () => {
  const p = await openPage();
  assert.equal(p.status().hidden, true);
  assert.equal(p.status().textContent, "");
  const { google, email } = controls(p);
  assert.equal(email.disabled, false);
  assert.notEqual(google.getAttribute("aria-disabled"), "true", "a healthy page's Google control is live");
  assert.equal(google.className, "btn btn-auth google", "and no new class");
  assert.equal(p.nav.length, 0);
});

test("a 4xx other than 401 is not an outage either", async () => {
  for (const status of [400, 403, 404, 429]) {
    const p = await openPage({ server: offFor(status) });
    assert.equal(p.status().hidden, true, `${status} shows nothing`);
    assert.equal(p.doc.getElementById("email-btn").disabled, false, `${status} leaves the button live`);
  }
});

test("a healthy /api/me still sends the signed-in visitor to the app, with no notice", async () => {
  const p = await openPage({ server: (path) => (path === "/api/me" ? json(200, { id: "u1", email: "a@b.c", csrf: "t" }) : json(401, {})) });
  assert.deepEqual(p.nav.at(-1), ["replace", "/"]);
  assert.equal(p.status().hidden, true);
});

test("arriving from the app with ?login=unavailable shows the notice; a later healthy check clears it", async () => {
  const down = await openPage({ search: `?login=${UNAVAILABLE_FLAG}`, server: offFor(500) });
  assert.equal(down.status().textContent, NOTICE);
  assert.equal(down.doc.getElementById("email-btn").disabled, true);

  // The API answered 401 this time, so it is back: sign-in works again and the notice goes.
  const back = await openPage({ search: `?login=${UNAVAILABLE_FLAG}` });
  assert.equal(back.status().hidden, true);
  assert.equal(back.status().textContent, "");
  assert.equal(back.doc.getElementById("email-btn").disabled, false);
  assert.equal(back.doc.getElementById("google-btn").getAttribute("aria-disabled"), "false");
});

test("the app's signed-out path sends an unreachable API to the login page with the flag, a 401 without it", () => {
  const install = (loc) => {
    let signedOut, unavailable;
    installSignedOutRedirect({ setSignedOutHandler: (f) => { signedOut = f; }, setApiUnavailableHandler: (f) => { unavailable = f; } }, loc);
    return { signedOut, unavailable };
  };
  const seen = [];
  const loc = { pathname: "/", search: "", replace: (u) => seen.push(u) };
  const app = install(loc);
  app.signedOut();
  app.unavailable();
  assert.deepEqual(seen, ["/login.html", "/login.html?login=unavailable"]);

  // Already on the login page: nothing navigates, login.js reports the outage itself.
  const here = install({ pathname: "/login.html", search: "", replace: (u) => seen.push(u) });
  here.unavailable();
  assert.equal(seen.length, 2);

  // A 401 on an app page that already carries the flag drops it: only a real outage may claim one.
  const faked = install({ pathname: "/", search: `?login=${UNAVAILABLE_FLAG}`, replace: (u) => seen.push(u) });
  faked.signedOut();
  assert.equal(seen.at(-1), "/login.html");

  // An older caller that only knows about the signed-out handler still installs cleanly.
  assert.doesNotThrow(() => installSignedOutRedirect({ setSignedOutHandler: () => {} }, loc));
});


const WAKING = "Waking up the server. This can take up to two minutes.";

test("a server that is slow to answer gets the waking message, which clears once it answers", async () => {
  let answer;
  const slow = (path) => (path === "/api/me" ? new Promise((r) => { answer = r; }) : json(401, {}));
  const p = await openPage({ server: slow });
  assert.equal(p.status().hidden, true, "nothing for the first few seconds");
  await new Promise((r) => setTimeout(r, 5100));
  assert.equal(p.status().textContent, WAKING);
  assert.equal(p.doc.getElementById("email-btn").disabled, true);

  answer(json(401, {}));
  await new Promise((r) => setTimeout(r, 10));
  assert.equal(p.status().hidden, true);
  assert.equal(p.doc.getElementById("email-btn").disabled, false);
});
