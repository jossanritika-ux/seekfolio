// What the visitor has agreed to, and the one choice that has to survive a sign-in round trip.
// POLICY_VERSION is the "Effective date" of docs/legal/*.md; tools/consent-ui.test.mjs pins them together.
// No markup and no network here: sync.js records consents through api.js.
export const POLICY_VERSION = "2026-12-27";

// The tick on the sign-in page is kept for one hour so the account it signs in can be recorded as having agreed.
// localStorage, not sessionStorage: an emailed sign-in link usually opens in a new tab, which has no session
// storage of the first. The entry is removed as soon as it is used, and on every visit to the sign-in page.
export const PENDING_KEY = "seekfolio-terms-pending";
const PENDING_MAX_AGE_MS = 60 * 60 * 1000;

const store = () => { try { return globalThis.localStorage; } catch { return null; } };

export function setPendingTerms(on, now = Date.now()) {
  try { if (on) store()?.setItem(PENDING_KEY, String(now)); else store()?.removeItem(PENDING_KEY); } catch { /* no storage: the in-app notice asks instead */ }
}

// True once, when a fresh tick is waiting; the entry is removed either way.
export function takePendingTerms(now = Date.now()) {
  let at = NaN;
  try { const raw = store()?.getItem(PENDING_KEY); at = raw == null ? NaN : Number(raw); store()?.removeItem(PENDING_KEY); } catch { return false; }
  return Number.isFinite(at) && now - at >= 0 && now - at < PENDING_MAX_AGE_MS;
}

// A consent record as GET /api/me/state sends it: {policyVersion, grantedAt, withdrawnAt}.
export const consentOn = (record) => !!record && !record.withdrawnAt;
// Dates in the YYYY-MM-DD form compare as text; anything else counts as older than the current version.
export const termsCurrent = (record) => consentOn(record) && /^\d{4}-\d{2}-\d{2}$/.test(record.policyVersion || "") && record.policyVersion >= POLICY_VERSION;
