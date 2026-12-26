// Where a visitor goes when the API says they are not signed in. Kept apart from session.js so the
// session logic stays free of page navigation; api.js installs it for the real page.
// A `login` flag on the current address (`failed`, `expired`) is carried to the login page, because
// a failed sign-in lands on `/?login=failed` and from there the visitor is sent on to sign in again.

export const LOGIN_PAGE = "/login.html";

// The flag for "GET /api/me answered 5xx, or did not answer at all". That is not a failed sign-in: the
// login page says sign-in is unavailable and leaves its controls off rather than inviting a try that
// cannot work. A 401, the ordinary signed-out case, still takes the plain path above.
export const UNAVAILABLE_FLAG = "unavailable";

export function loginUrl(search = "") {
  const flag = new URLSearchParams(search).get("login");
  // The outage flag is never carried on from the address bar: only a real outage, below, may claim one.
  if (flag === UNAVAILABLE_FLAG) return LOGIN_PAGE;
  return flag && /^[a-z]{1,20}$/.test(flag) ? `${LOGIN_PAGE}?login=${flag}` : LOGIN_PAGE;
}

const onLoginPage = (loc) => loc.pathname === LOGIN_PAGE || loc.pathname === "/login";

export function installSignedOutRedirect(session, loc = globalThis.location) {
  session.setSignedOutHandler(() => {
    // Some static hosts serve /login.html at /login; either way the visitor is already there.
    if (onLoginPage(loc)) return;
    loc.replace(loginUrl(loc.search));
  });
  // The app has no screen of its own for an unreachable API, so the same path runs, carrying the reason:
  // the login page then says sign-in is unavailable instead of showing the usual sign-in prompt.
  session.setApiUnavailableHandler?.(() => {
    if (onLoginPage(loc)) return;
    loc.replace(`${LOGIN_PAGE}?login=${UNAVAILABLE_FLAG}`);
  });
}
