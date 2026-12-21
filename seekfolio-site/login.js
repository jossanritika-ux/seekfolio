/* The login page. The page's CSP allows no inline script, so the behaviour lives here: the email
   form (submitted by fetch, never by the browser, so form-action stays 'none'), the Google link,
   the status messages, the "Watch the tour" dialog and the animated hero panel. A visitor who is
   already signed in goes straight to the app. */
import { startHeroPanel } from "./hero-panel.js";

const $ = (id) => document.getElementById(id);
const status = $("auth-status");

function show(text, kind) {
  status.textContent = text;
  status.className = `t-body-14 banner auth-msg${kind === "error" ? " warn" : ""}`;
  status.hidden = false;
}

const LOGIN_FLAGS = {
  failed: "Sign-in did not work, try again.",
  expired: "That sign-in link has expired or was already used. Ask for a new one.",
};

function wireEmail() {
  const form = $("email-form"), input = $("email"), btn = $("email-btn");
  form.addEventListener("submit", async (ev) => {
    ev.preventDefault();
    const email = input.value.trim();
    if (!email || !input.checkValidity()) { show("Enter a valid email address.", "error"); input.focus(); return; }
    btn.disabled = true;
    try {
      const r = await fetch("/api/auth/email", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email }),
        credentials: "same-origin",
        referrerPolicy: "no-referrer",
      });
      if (r.status === 202) {
        // The same words for every address: the page never says whether an account exists.
        show("Check your email. If the address can sign in, a link is on its way. It works once and expires soon.", "ok");
      } else if (r.status === 429) {
        const secs = Math.max(1, parseInt(r.headers?.get?.("Retry-After") ?? "", 10) || 60);
        show(`Too many tries. Try again in ${secs} ${secs === 1 ? "second" : "seconds"}.`, "error");
      } else if (r.status === 400) {
        show("That does not look like an email address.", "error");
      } else {
        show("Could not send the link. Try again in a moment.", "error");
      }
    } catch {
      show("Could not reach SeekFolio. Check your connection, then try again.", "error");
    } finally {
      btn.disabled = false;
    }
  });
}

// The link works as a plain navigation. With script, it first asks whether Google sign-in is on:
// the server answers 404 when it is off, and a browser 404 page would be a dead end.
function wireGoogle() {
  const link = $("google-btn");
  link.addEventListener("click", async (ev) => {
    ev.preventDefault();
    const href = link.getAttribute("href");
    try {
      const r = await fetch(href, { redirect: "manual", credentials: "same-origin" });
      if (r.status === 404) { show("Google sign-in is not available here. Use your email instead.", "error"); return; }
    } catch { /* fall through: let the browser try */ }
    location.assign(href);
  });
}

function wireTour() {
  const dialog = $("tour"), openBtn = $("tour-open"), closeBtn = $("tour-close"), tourVideo = $("tour-video");
  if (!(dialog && openBtn && closeBtn && tourVideo)) return;
  openBtn.addEventListener("click", () => {
    dialog.showModal(); // moves focus to the close button (autofocus)
    tourVideo.currentTime = 0;
    tourVideo.play().catch(() => {});
  });
  closeBtn.addEventListener("click", () => dialog.close());
  // Fires for the close button and for Escape, which <dialog> handles natively.
  dialog.addEventListener("close", () => { tourVideo.pause(); openBtn.focus(); });
}

async function init() {
  const flag = new URLSearchParams(location.search).get("login");
  if (flag && LOGIN_FLAGS[flag]) show(LOGIN_FLAGS[flag], "error");

  wireEmail();
  wireGoogle();
  wireTour();
  // Returns null and leaves the screenshot in place when motion is reduced.
  startHeroPanel();

  // Already signed in: go to the app. A plain check of the existing cookie, so this page never runs the
  // local dev sign-in (that would sign you in and bounce you away before you could see the page).
  // `?preview=1` stays on the page even when signed in, to look at the design.
  if (new URLSearchParams(location.search).has("preview")) return;
  try {
    const r = await fetch("/api/me", { credentials: "same-origin", referrerPolicy: "no-referrer" });
    if (r.ok) location.replace("/");
  } catch { /* the API is unreachable: stay here, the email form reports its own errors */ }
}

init();
