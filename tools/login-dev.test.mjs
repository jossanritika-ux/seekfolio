// With the local dev sign-in switch on, the login page signs the browser in and goes to the app,
// so the app looks exactly as it did before the login page existed. Own file: api.js tries the dev
// endpoint once per page load and the harness shares one api.js per process.
import { test } from "node:test";
import assert from "node:assert/strict";
import { json, openPage } from "./login-harness.mjs";

test("with the dev sign-in switch on, the login page signs in and goes to the app", async () => {
  let isIn = false;
  const p = await openPage({
    server: (path) => {
      if (path === "/api/auth/dev") { isIn = true; return json(204, null); }
      if (path === "/api/me") return isIn ? json(200, { id: "dev", email: "dev@seekfolio.local", csrf: "t" }) : json(401, {});
      return json(401, {});
    },
  });
  assert.deepEqual(p.nav.at(-1), ["replace", "/"]);
});

