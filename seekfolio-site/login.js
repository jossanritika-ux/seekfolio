/* The login page. The page's CSP allows no inline script, so the behaviour lives here: the email
   form (submitted by fetch, never by the browser, so form-action stays 'none'), the Google link,
   the status messages, the "Watch the tour" dialog and the animated hero panel. A visitor who is
   already signed in goes straight to the app. */
import { startHeroPanel } from "./hero-panel.js";
import { isDemo } from "./demo.js";
import { startCoach } from "./coach.js";
import { UNAVAILABLE_FLAG } from "./signed-out.js";
import "./analytics.js";
import { setPendingTerms } from "./consent.js";

const $ = (id) => document.getElementById(id);
const status = $("auth-status");

function show(text, kind) {
  status.textContent = text;
  status.className = `t-body-14 banner auth-msg${kind === "error" ? " warn" : ""}`;
  status.hidden = false;
}

// Cloudflare keeps serving this page when the API does not answer, so sign-in cannot work and the page says
// so rather than looking broken. It names no cause on purpose: from here an exhausted free-tier quota, an
// outage and a restart look alike, and the page must not claim to know which. Wording the owner's, 2026-12-25.
const API_DOWN = "Sign-in is unavailable right now. Please try again later — your saved jobs and applications are safe.";

// The free server sleeps when nobody is using it, and the first request then waits while it starts. After a few
// seconds without an answer the page says so; after much longer it gives up and shows the notice above.
const API_WAKING = "Waking up the server. This can take up to two minutes.";
const WAKING_AFTER_MS = 5000, GIVE_UP_AFTER_MS = 150000;

const LOGIN_FLAGS = {
  failed: "Sign-in did not work, try again.",
  expired: "That sign-in link has expired or was already used. Ask for a new one.",
  [UNAVAILABLE_FLAG]: API_DOWN,
};

// While the API is unreachable the two sign-in controls must not pretend to work. Nothing here is touched
// unless the notice is showing, so a healthy page renders exactly as it did before. The Google control is a
// link, which cannot be `disabled`: it carries aria-disabled and the `.btn.disabled` rule styles.css already
// has for a dead button, and the click handler refuses.
let apiDown = false;
// The demo's host sleeps often, so there the controls stay usable while it wakes: a request simply waits for it.
let waking = false;
const DEMO_WAKING = "The server is waking up. You can sign in now; sending the link may take up to two minutes.";

// Both boxes must be ticked before either sign-in control works; the tick is kept for the account that signs in.
let ticked = false;
const TICK_FIRST = "Tick both boxes to continue.";

function signInEnabled() {
  const on = ticked && !apiDown;
  const link = $("google-btn"), btn = $("email-btn");
  if (link) { link.classList.toggle("disabled", !on); link.setAttribute("aria-disabled", String(!on)); }
  if (btn) btn.disabled = !on;
}

function apiIsDown() {
  apiDown = true;
  show(API_DOWN, "error");
  signInEnabled();
}

// Still no answer: sign-in cannot work yet, so the controls are off until the check above comes back.
function apiIsWaking() {
  if (isDemo()) { waking = true; show(DEMO_WAKING); return; }
  apiDown = true;
  show(API_WAKING);
  signInEnabled();
}

// A later check answered, so the API is back: clear the notice and let the visitor sign in again.
function apiIsUp() {
  if (waking) { waking = false; status.hidden = true; status.textContent = ""; }
  if (!apiDown) return;
  apiDown = false;
  status.hidden = true;
  status.textContent = "";
  signInEnabled();
  const flag = new URLSearchParams(location.search).get("login");
  if (flag !== UNAVAILABLE_FLAG && LOGIN_FLAGS[flag]) show(LOGIN_FLAGS[flag], "error");
}

function wireEmail() {
  const form = $("email-form"), input = $("email"), btn = $("email-btn");
  form.addEventListener("submit", async (ev) => {
    ev.preventDefault();
    if (apiDown) return; // Enter in the field submits the form even when the button is disabled
    if (!ticked) { show(TICK_FIRST, "error"); return; }
    const email = input.value.trim();
    if (!email || !input.checkValidity()) { show("Enter a valid email address.", "error"); input.focus(); return; }
    btn.disabled = true;
    if (waking) { waking = false; show("Sending your link. The server is waking up, so this can take up to two minutes."); }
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
    if (apiDown) return;
    if (!ticked) { show(TICK_FIRST, "error"); return; }
    const href = link.getAttribute("href");
    try {
      const r = await fetch(href, { redirect: "manual", credentials: "same-origin" });
      if (r.status === 404) { show("Google sign-in is not available here. Use your email instead.", "error"); return; }
    } catch { /* fall through: let the browser try */ }
    location.assign(href);
  });
}

function wireConsent() {
  const age = $("age-ok"), terms = $("terms-ok");
  setPendingTerms(false); // a tick from an earlier visit is not this one: the boxes start unticked
  const changed = () => {
    ticked = age.checked && terms.checked;
    setPendingTerms(ticked);
    signInEnabled();
    if (ticked && status.textContent === TICK_FIRST) { status.hidden = true; status.textContent = ""; }
  };
  age.addEventListener("change", changed);
  terms.addEventListener("change", changed);
  signInEnabled();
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
  const preview = new URLSearchParams(location.search).has("preview");
  // The app got no good answer and sent the visitor here. Most often the server is only waking, and the check
  // below settles which it is.
  if (flag === UNAVAILABLE_FLAG) preview ? apiIsDown() : apiIsWaking();
  else if (flag && LOGIN_FLAGS[flag]) show(LOGIN_FLAGS[flag], "error");

  if (isDemo()) {
    const note = document.createElement("p");
    note.className = "t-body-14 banner";
    note.textContent = "Portfolio demo: jobs are invented, and some features only simulate what they would do.";
    $("google-btn").before(note);
    // Google sign-in is not set up for the demo, so only email is offered.
    $("google-btn").style.display = "none";
    document.querySelector(".auth-or").style.display = "none";
    const newHere = [...document.querySelectorAll(".hero-auth p")].find((p) => p.textContent.startsWith("New here?"));
    if (newHere) newHere.textContent = "New here? Signing in with your email creates your account.";
    // The page's own headline describes reading real postings, which the demo does not do.
    document.querySelector(".eyebrow.brand").textContent = "Portfolio demo";
    document.querySelector(".hero-title").textContent = "See how SeekFolio matches roles to your work";
    document.querySelector(".hero-sub").textContent = "Try the app with sample job postings: set your fit rules, browse matches and track applications.";
  }

  wireConsent();
  wireEmail();
  wireGoogle();
  wireTour();
  // Returns null and leaves the screenshot in place when motion is reduced.
  startHeroPanel();

  // Already signed in: go to the app. A plain check of the existing cookie, so this page never runs the
  // local dev sign-in (that would sign you in and bounce you away before you could see the page).
  // `?preview=1` stays on the page even when signed in, to look at the design.
  if (preview) return;
  const slow = setTimeout(apiIsWaking, WAKING_AFTER_MS);
  // The tour waits a moment, so someone already signed in on an awake server has left before it appears. It does
  // not cover a notice about a failed or expired link.
  let leaving = false;
  if (isDemo() && (!flag || flag === UNAVAILABLE_FLAG)) setTimeout(() => { if (!leaving) startCoach(); }, 900);
  try {
    const r = await fetch("/api/me", { credentials: "same-origin", referrerPolicy: "no-referrer", signal: AbortSignal.timeout(GIVE_UP_AFTER_MS) });
    if (r.ok) (leaving = true), location.replace(isDemo() ? "/?app" : "/"); // "?app" tells the app not to send them straight back
    // A 5xx is the API itself; a 401 is the ordinary signed-out visitor and any other 4xx is not an outage,
    // so both leave the page exactly as it was.
    else if (r.status >= 500) apiIsDown();
    else apiIsUp();
  } catch { apiIsDown(); /* no answer at all: say so, rather than leave a silent dead end */ }
  finally { clearTimeout(slow); }
}

init();
