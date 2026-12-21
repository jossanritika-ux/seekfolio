// The login page never runs the local dev sign-in (it would sign the browser in and bounce it to the
// app before the page could be seen); an existing session still goes to the app; ?preview=1 stays.
import { test } from "node:test";
import assert from "node:assert/strict";
import { json, openPage } from "./login-harness.mjs";

test("a signed-out visitor stays on the login page and no dev sign-in is attempted", async () => {
  const seen = [];
  const p = await openPage({ server: (path) => { seen.push(path); return json(401, {}); } });
  assert.ok(!seen.includes("/api/auth/dev"));
  assert.ok(!p.nav.some(([kind]) => kind === "replace"));
});

test("a visitor with a session goes to the app", async () => {
  const p = await openPage({ server: (path) => path === "/api/me" ? json(200, { id: "u", email: "a@b.test", csrf: "t" }) : json(401, {}) });
  assert.deepEqual(p.nav.at(-1), ["replace", "/"]);
});

test("?preview=1 stays on the page even with a session", async () => {
  const p = await openPage({ search: "?preview=1", server: () => json(200, { id: "u", email: "a@b.test", csrf: "t" }) });
  assert.ok(!p.nav.some(([kind]) => kind === "replace"));
});
