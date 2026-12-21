// Where a visitor goes when the API says they are not signed in. Kept apart from session.js so the
// session logic stays free of page navigation; api.js installs it for the real page.
// A `login` flag on the current address (`failed`, `expired`) is carried to the login page, because
// a failed sign-in lands on `/?login=failed` and from there the visitor is sent on to sign in again.

export const LOGIN_PAGE = "/login.html";

export function loginUrl(search = "") {
  const flag = new URLSearchParams(search).get("login");
  return flag && /^[a-z]{1,20}$/.test(flag) ? `${LOGIN_PAGE}?login=${flag}` : LOGIN_PAGE;
}

export function installSignedOutRedirect(session, loc = globalThis.location) {
  session.setSignedOutHandler(() => {
    // Some static hosts serve /login.html at /login; either way the visitor is already there.
    if (loc.pathname === LOGIN_PAGE || loc.pathname === "/login") return;
    loc.replace(loginUrl(loc.search));
  });
}
