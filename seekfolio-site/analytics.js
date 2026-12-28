// Microsoft Clarity (heatmaps and session recordings), loaded only after the visitor says yes.
//
// Imported for its side effect by app.js, login.js and company.js — not added as a second <script>
// tag, because tools/login-page.test.mjs pins the first module script in login.html to login.js,
// and because prepare-pages.sh's module-existence check follows imports.
//
// Three rules hold this together:
//   1. While CLARITY_PROJECT_ID is still the placeholder the module does nothing at all — no banner,
//      no network, no storage write. Local development and every test stay quiet until the owner
//      pastes the real project id in.
//   2. Nothing from Microsoft runs before consent. The tag is fetched by creating a <script src=...>
//      rather than by pasting Microsoft's inline snippet, which would need script-src 'unsafe-inline'.
//   3. A refusal is remembered, so the banner is asked once and never again.
//   4. A Global Privacy Control signal (navigator.globalPrivacyControl === true) is a refusal: no banner, no tag,
//      even over an earlier "Allow", because GPC is an opt-out. It writes nothing, so the stored choice is
//      neither changed nor lost: with GPC off again, that choice applies as before.
//
// Masking: Clarity masks every input field's value in all three of its masking modes and says that
// this cannot be customized, so the sign-in email should never reach a recording. The form also
// carries data-clarity-mask="true" in login.html as a second line of defence, and we grant only
// analytics storage, never ad storage.
//
// Typed text is not the only personal text on a page, so the app masks by default rather than per element:
// index.html carries data-clarity-mask="true" on #app, which covers everything app.js draws — the resume
// preview and its parsed details, the cover letter's contenteditable paragraphs, the notes on an application,
// the account's email address in Settings. Nothing inside it is unmasked. Only the consent banner below,
// which is appended to <body>, is outside and stays visible.
export const CLARITY_PROJECT_ID = "zzdsvtlbf7";

const PLACEHOLDER_ID = "REPLACE_WITH_CLARITY_PROJECT_ID";

// Same naming as the other browser-storage keys in this app (app.js:17, app.js:898, coach.js:3).
export const CONSENT_KEY = "seekfolio-analytics-consent";
export const GRANTED = "granted";
export const REFUSED = "refused";

const BANNER_ID = "consent-banner";
const TAG_ID = "clarity-tag";

// Storage can throw (Safari private mode, a blocked third-party frame). Losing the choice is
// survivable — the banner simply asks again — so every access is wrapped.
const readChoice = () => {
  try { return localStorage.getItem(CONSENT_KEY); } catch { return null; }
};
const writeChoice = (value) => {
  try { localStorage.setItem(CONSENT_KEY, value); } catch { /* no storage: ask again next visit */ }
};

function loadClarity(projectId) {
  if (document.getElementById(TAG_ID)) return;
  // Microsoft's tag expects the queue its inline snippet would have made, and throws without it.
  window.clarity = window.clarity || function () { (window.clarity.q = window.clarity.q || []).push(arguments); };
  const tag = document.createElement("script");
  tag.id = TAG_ID;
  tag.async = true;
  tag.src = `https://www.clarity.ms/tag/${encodeURIComponent(projectId)}`;
  // If Microsoft is unreachable or blocked, drop the element and leave the page exactly as it was.
  tag.addEventListener("error", () => tag.remove());
  tag.addEventListener("load", () => {
    // Clarity's own consent signal. Analytics storage only: SeekFolio runs no advertising, so the
    // Microsoft advertising cookies (MUID and friends) stay denied.
    try { window.clarity?.("consentv2", { ad_Storage: "denied", analytics_Storage: "granted" }); } catch { /* tag changed shape: nothing to do */ }
  });
  (document.head || document.documentElement).appendChild(tag);
}

function showBanner(projectId) {
  if (document.getElementById(BANNER_ID)) return;
  const banner = document.createElement("aside");
  banner.id = BANNER_ID;
  banner.className = "consent";
  // A landmark with an accessible name, so a screen reader can reach it and skip it. It is not a
  // dialog: focus is not moved or trapped, and the page underneath stays usable.
  banner.setAttribute("role", "region");
  banner.setAttribute("aria-label", "Cookie choice");
  banner.innerHTML = `
    <p class="t-body-14 consent-text">Can SeekFolio see how this page is used? Microsoft Clarity would record
      clicks, scrolling and a replay of your visit, to find what is confusing. It is off until you say yes, and
      typed text is hidden. <a href="/cookies.html">Cookie notice</a></p>
    <div class="consent-actions">
      <button class="btn sm" type="button" data-consent="${REFUSED}">No thanks</button>
      <button class="btn primary sm" type="button" data-consent="${GRANTED}">Allow</button>
    </div>`;
  banner.addEventListener("click", (e) => {
    const choice = e.target.closest?.("[data-consent]")?.dataset.consent;
    if (!choice) return;
    writeChoice(choice);
    banner.remove();
    if (choice === GRANTED) loadClarity(projectId);
  });
  document.body.appendChild(banner);
}

// Exported so the tests can drive it with a real-looking id; the page path below calls it with none.
export function startAnalytics(projectId = CLARITY_PROJECT_ID) {
  if (!projectId || projectId === PLACEHOLDER_ID) return "off";
  if (globalThis.window?.navigator?.globalPrivacyControl === true) return REFUSED;
  const choice = readChoice();
  if (choice === GRANTED) { loadClarity(projectId); return GRANTED; }
  if (choice === REFUSED) return REFUSED;
  if (document.body) showBanner(projectId);
  else document.addEventListener("DOMContentLoaded", () => showBanner(projectId), { once: true });
  return "asked";
}

startAnalytics();
