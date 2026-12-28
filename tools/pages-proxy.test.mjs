import test from "node:test";
import assert from "node:assert/strict";
import { onRequest } from "../functions/api/[[path]].js";

const env = { API_ORIGIN: "https://api.example.test", PROXY_SECRET: "the-secret" };

async function forward(request, bindings = env) {
  const real = globalThis.fetch;
  let sent;
  globalThis.fetch = async (url, init) => { sent = { url, ...init }; return new Response("ok"); };
  try {
    const response = await onRequest({ request, env: bindings });
    return { sent, response };
  } finally { globalThis.fetch = real; }
}

test("a visitor cannot choose their own address or send their own secret", async () => {
  const { sent } = await forward(new Request("https://site.test/api/me", {
    headers: {
      "CF-Connecting-IP": "203.0.113.7",
      "X-Seekfolio-Client-Address": "198.51.100.1",
      "X-Seekfolio-Proxy-Secret": "guess",
      "X-Forwarded-For": "198.51.100.2",
    },
  }));
  assert.equal(sent.headers.get("X-Seekfolio-Client-Address"), "203.0.113.7");
  assert.equal(sent.headers.get("X-Seekfolio-Proxy-Secret"), "the-secret");
  assert.equal(sent.headers.get("X-Forwarded-For"), null);
});

test("path, query, method, body and session headers reach the API", async () => {
  const { sent } = await forward(new Request("https://site.test/api/alerts/unsubscribe?t=a%2Bb", {
    method: "POST",
    headers: { cookie: "__Host-session=x", "X-SeekFolio-CSRF": "c", "content-type": "application/json", origin: "https://site.test" },
    body: '{"a":1}',
  }));
  assert.equal(sent.url, "https://api.example.test/api/alerts/unsubscribe?t=a%2Bb");
  assert.equal(sent.method, "POST");
  assert.equal(new TextDecoder().decode(sent.body), '{"a":1}');
  assert.equal(sent.headers.get("cookie"), "__Host-session=x");
  assert.equal(sent.headers.get("x-seekfolio-csrf"), "c");
  assert.equal(sent.headers.get("origin"), null);
  assert.equal(sent.redirect, "manual");
});

// The sign-in confirm page posts a plain form and has no script, so it cannot send X-SeekFolio-CSRF, and the
// API's accounts/SameOrigin check has only Sec-Fetch-Site to go on once Origin is withheld. Drop it here and
// every cross-site post of an emailed token would look same-origin to the API.
test("Sec-Fetch-Site reaches the API, so a cross-site form post can still be told apart", async () => {
  for (const site of ["same-origin", "cross-site", "none"]) {
    const { sent } = await forward(new Request("https://site.test/api/auth/email/verify", {
      method: "POST",
      headers: {
        "content-type": "application/x-www-form-urlencoded",
        "sec-fetch-site": site,
        origin: "https://evil.test",
      },
      body: "token=abc",
    }));
    assert.equal(sent.headers.get("sec-fetch-site"), site);
    assert.equal(sent.headers.get("origin"), null, "Origin is still withheld, as the jobs CORS rules need");
  }
});

test("refuses to forward when a binding is missing", async () => {
  const { sent, response } = await forward(new Request("https://site.test/api/me"), { API_ORIGIN: env.API_ORIGIN });
  assert.equal(sent, undefined);
  assert.equal(response.status, 503);
});
