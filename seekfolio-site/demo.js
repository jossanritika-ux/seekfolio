// The hosted site (seekfolio.org and its pages.dev previews). Its server sleeps when unused and it reads no Workday
// boards, so a few waits and words differ there. Decided by the address, so a local copy keeps its own wording.
export const isDemo = (loc = globalThis.location) => /(^|\.)seekfolio\.(org|pages\.dev)$/.test(loc?.hostname ?? "");

// Google sign-in on the hosted site. The API turns it on only when both SEEKFOLIO_GOOGLE_CLIENT_ID and
// SEEKFOLIO_GOOGLE_CLIENT_SECRET are set, and no public endpoint reports whether they are: GET /api/auth/google
// answers 404 when off and starts the OAuth redirect when on, so the page cannot ask without starting a sign-in.
// Set this to true once Google sign-in is configured for the hosted site.
export const HOSTED_GOOGLE_SIGN_IN = false;
export const googleSignInOffered = (loc = globalThis.location) => HOSTED_GOOGLE_SIGN_IN || !isDemo(loc);
