// Cloudflare Pages Function: forwards /api/* to the API on Render, so the browser only ever talks to the site's
// own origin (the session cookie is __Host- and SameSite=Lax). See docs/deployment/infra-setup.md section 4.
//
// Bindings, set on the Pages project:
//   API_ORIGIN    the Render service, e.g. https://<service>.onrender.com
//   PROXY_SECRET  a SECRET binding, equal to SEEKFOLIO_API_CLIENT_ADDRESS_SECRET on Render

// Only these are copied from the visitor. Everything else, including any address or secret header they send,
// is left behind. Origin is left out on purpose: to the API every request here is a server-to-server one, and
// forwarding it would put the jobs endpoints' CORS rules in play for every ordinary same-origin request.
//
// Sec-Fetch-Site IS forwarded, and has to be. The sign-in confirm page posts a plain form and carries no
// script, so it cannot send X-SeekFolio-CSRF; accounts/SameOrigin is what stops an auto-submitting form on
// an attacker's site from signing this browser into the attacker's account, and with Origin withheld,
// Sec-Fetch-Site is the only thing left that tells a cross-site POST from a same-origin one. The browser
// sets it itself and a page cannot forge it, and Spring's CORS handling ignores it, so nothing else changes.
const FORWARDED = [
  "accept",
  "accept-language",
  "content-type",
  "cookie",
  "if-none-match",
  "sec-fetch-site",
  "user-agent",
  "x-seekfolio",
  "x-seekfolio-csrf",
];

export async function onRequest({ request, env }) {
  // Without the secret every visitor would share one rate-limit budget, so refuse rather than limp along.
  if (!env.API_ORIGIN || !env.PROXY_SECRET) {
    return new Response('{"error":"proxy_not_configured"}', {
      status: 503,
      headers: { "Content-Type": "application/json" },
    });
  }

  const incoming = new URL(request.url);
  const target = new URL(env.API_ORIGIN);
  target.pathname = incoming.pathname;
  target.search = incoming.search;

  const headers = new Headers();
  for (const name of FORWARDED) {
    const value = request.headers.get(name);
    if (value !== null) headers.set(name, value);
  }
  const address = request.headers.get("CF-Connecting-IP");
  if (address) headers.set("X-Seekfolio-Client-Address", address);
  headers.set("X-Seekfolio-Proxy-Secret", env.PROXY_SECRET);

  const hasBody = request.method !== "GET" && request.method !== "HEAD";
  // redirect: "manual" hands a redirect (Google sign-in) to the browser instead of following it here.
  return fetch(target.toString(), {
    method: request.method,
    headers,
    body: hasBody ? await request.arrayBuffer() : undefined,
    redirect: "manual",
  });
}
