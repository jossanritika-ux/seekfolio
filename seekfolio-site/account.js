// What the signed-in account adds to the app: job alerts, saved searches, download and delete, your resume, sign out
// (all in Profile > Settings), the "Save this search" button on Jobs, and the offer to copy this browser's
// old saved data into the account (a banner on Today). Same-origin calls only, through api.js; every
// user-provided string (an email, a search name) goes through `esc` before it is rendered.
import { api } from "./api.js";
import { session } from "./session.js";
import { countryName } from "./job-fields.js";
import { consentOn } from "./consent.js";

const FREQUENCIES = [["AFTER_CRAWL", "After each update"], ["DAILY", "Daily"], ["WEEKLY", "Weekly"], ["OFF", "Off"]];
const WORK_MODES = { "Remote only": "remote", Hybrid: "hybrid", "On-site": "onsite" };
const SEARCH_PROBLEMS = {
  invalid: "That search can’t be saved.",
  limit_reached: "You can keep up to 20 saved searches. Remove one first.",
  too_large: "That search is too big to save.",
};

// The Jobs page's filters, shaped for POST /api/me/searches. Only what the page really filters on goes in:
// the job-title chips and the Country, State and City boxes, plus the Location rule when it names one mode
// ("Remote or hybrid" is two modes, so it is left out). The salary floor is a fit rule, not a filter.
export function filtersOf(S) {
  const f = {};
  const titles = Object.keys(S.titles || {}).filter((t) => S.titles[t]);
  if (titles.length) f.titles = titles;
  if (/^[A-Za-z]{2}$/.test(S.country || "")) {
    f.countries = [S.country.toUpperCase()];
    if (S.region) f.regions = [S.region];
    if (S.city) f.cities = [S.city];
  }
  if (WORK_MODES[S.loc]) f.workMode = WORK_MODES[S.loc];
  return f;
}

// A short name for a saved search, at most 100 characters (the API's limit).
export function nameOf(f) {
  const titles = f.titles || [];
  const place = [f.cities?.[0], f.regions?.[0], f.countries?.[0] && countryName(f.countries[0])].filter(Boolean);
  const parts = [titles.slice(0, 2).join(", ") + (titles.length > 2 ? ` +${titles.length - 2}` : ""), place.join(", "), f.workMode].filter(Boolean);
  return (parts.join(" · ") || "My search").slice(0, 100);
}

const describe = (f = {}) => [
  f.titles?.join(", "), [f.cities, f.regions, f.countries?.map(countryName)].flatMap((l) => l || []).join(", "),
  f.workMode, f.minPay ? `pay from ${f.minPay}` : "", f.families?.join(", "),
].filter(Boolean).join(" · ");

const plural = (n, word) => `${n} ${word}${n === 1 ? "" : "s"}`;

// `h` is what the page hands in: esc, btn, render, toast, download, navigate, and the live state and ui objects.
export function createAccount(h) {
  const { esc, btn, check } = h;
  const notice = { age: false, terms: false, busy: false, error: false }; // the update notice's boxes
  const acct = { me: null, searches: null, loading: false, failed: false, alertError: "", busy: false };
  const banner = { state: "unknown", error: false, message: "" }; // unknown, checking, none, offer, copying, done, hidden

  // Loads who is signed in and the saved searches, once; the settings view calls this on every render.
  function ensure() {
    if (acct.loading || acct.failed || (acct.me && acct.searches)) return;
    acct.loading = true;
    Promise.all([session.load(), api.get("/api/me/searches")])
      .then(([me, searches]) => { acct.me = me; acct.searches = searches; if (!me) acct.failed = true; })
      .catch(() => { acct.failed = true; })
      .finally(() => { acct.loading = false; h.render(); });
  }

  const rowStyle = `padding:12px 0;border-top:1px solid var(--border-default)`;
  const panel = (title, body) => `<div class="panel" style="margin-top:16px"><div class="t-heading-16">${title}</div>${body}</div>`;

  function settingsBlocks() {
    ensure();
    if (acct.failed) return panel("Your account", `<p class="t-body-14 muted" style="margin-top:8px">Couldn’t load your account details.</p><div style="margin-top:12px">${btn("Try again", { a: "acctretry" })}</div>`);
    if (!acct.me || !acct.searches) return panel("Your account", `<p class="t-body-14 muted" style="margin-top:8px" role="status">Loading your account…</p>`);
    const freq = acct.me.alertFrequency;
    const alerts = panel("Job alerts", `<p class="t-body-14 muted" style="margin-top:4px">Email me when new jobs match a saved search. Sent to ${esc(acct.me.email)}. Every email has an unsubscribe link.${freq === "OFF" ? " Alerts are off until you pick how often." : ""}</p>
      <div role="radiogroup" aria-label="Job alert emails" style="margin-top:8px">${FREQUENCIES.map(([k, l]) => `<button class="radio-row" role="radio" aria-checked="${freq === k}" data-a="alertfreq" data-v="${k}"><span class="radio ${freq === k ? "on" : ""}"></span><span class="t-body-14">${l}</span></button>`).join("")}</div>
      ${acct.alertError ? `<p class="t-body-14" style="margin-top:8px" role="alert">${esc(acct.alertError)}</p>` : ""}`);
    const searches = panel("Saved searches", acct.searches.length
      ? `<div style="margin-top:8px">${acct.searches.map((s) => `<div class="row between" style="${rowStyle};gap:16px"><div><div class="t-body-15-m">${esc(s.name)}</div><div class="t-body-14 muted">${esc(describe(s.filters))}</div></div>${btn("Remove", { a: "searchdel", v: s.id, cls: "ghost u" })}</div>`).join("")}</div>`
      : `<p class="t-body-14 muted" style="margin-top:4px">No saved searches yet. Set your filters on Jobs, then choose Save this search.</p>`);
    const data = panel("Your data", `<p class="t-body-14 muted" style="margin-top:4px">Download everything saved in your account, or delete the account. Data is removed after 7 days.</p>
      <div class="row" style="margin-top:16px">${btn("Download my data", { a: "acctexport" })}${btn("Delete my account", { a: "acctdelask", cls: "ghost u" })}</div>
      <p class="t-caption-12" style="margin-top:12px">Your rights and what we store: <a class="link" href="/privacy.html">Privacy Policy</a> · <a class="link" href="/terms.html">Terms</a></p>`);
    const out = panel("Sign out", `<div class="row between" style="margin-top:8px;gap:24px"><p class="t-body-14 muted">Signed in as ${esc(acct.me.email)}.</p>${btn("Sign out", { a: "signout" })}</div>`);
    return alerts + searches + (h.sync.real() ? resumePanel() + consentsPanel() : "") + data + out;
  }

  // The two things that are asked, as they stand. Withdrawing the resume consent is the Delete resume action above.
  function consentsPanel() {
    if (!h.sync.consentKnown()) return "";
    const day = (c) => esc(String(c.grantedAt || "").slice(0, 10));
    const terms = h.sync.consent("terms"), resume = h.sync.consent("resume_storage");
    return panel("Your consents", `<div class="row between" style="${rowStyle};margin-top:8px;gap:16px"><span class="t-body-14">Terms and Privacy Notice</span><span class="t-body-14 muted">${consentOn(terms) ? `Accepted on ${day(terms)}` : "Not accepted"}</span></div>
      <div class="row between" style="${rowStyle};gap:16px"><span class="t-body-14">Resume storage</span><span class="t-body-14 muted">${consentOn(resume) ? `On since ${day(resume)}` : "Off"}</span></div>
      <p class="t-body-14 muted" style="margin-top:8px">Deleting your resume also withdraws your consent to store it.</p>`);
  }

  // Shown, and not closable, to a signed-in account whose Terms and Privacy Notice agreement is missing or older
  // than the current version. Until it is accepted the page behind it cannot be used; the person can still sign out
  // or delete the account from here. An account with no record at all also confirms being 18 or older.
  function termsNotice() {
    if (!h.sync.needsTerms() || h.ui().modal) return "";
    const first = !h.sync.consent("terms");
    const ready = notice.terms && (!first || notice.age);
    return `<div class="scrim"><div class="modal" role="dialog" aria-modal="true" aria-labelledby="terms-notice-title" data-stop>
      <h2 class="t-heading-20" id="terms-notice-title">Privacy Notice and Terms</h2>
      <p class="t-body-15 muted" style="margin-top:12px">We updated our Privacy Notice and Terms. Your resume text is now stored on your account if you add one. Review and accept to keep using SeekFolio.</p>
      <p class="t-body-14" style="margin-top:12px"><a class="link" href="/privacy.html" target="_blank" rel="noopener">Privacy Notice</a> · <a class="link" href="/terms.html" target="_blank" rel="noopener">Terms</a></p>
      <div style="margin-top:12px">${first ? check(notice.age, "I am 18 or older", "noticeage", "") : ""}${check(notice.terms, "I agree to the Terms and have read the Privacy Notice", "noticeterms", "")}</div>
      ${notice.error ? `<p class="t-body-14" style="margin-top:8px" role="alert">Couldn’t save that. Try again.</p>` : ""}
      <div class="row wrap-row" style="margin-top:24px;gap:8px">${btn("Accept", { a: "noticeaccept", cls: "primary", dis: !ready || notice.busy })}${btn("Sign out", { a: "signout", cls: "ghost" })}${btn("Delete my account", { a: "acctdelask", cls: "ghost u" })}</div></div></div>`;
  }

  // Leaving drops this person's profile and resume from the page and from the saved copy in this browser.
  const leave = () => {
    const onb = h.S().onb;
    Object.assign(onb, { file: false, resumeLines: null, profile: { name: "", title: "", loc: "", years: "", site: "", email: "" }, skills: [] });
    session.clearOnboarding(); session.reset(); h.navigate("/login.html");
  };

  function resumePanel() {
    const { file, resumeLines: lines, err } = h.S().onb;
    const has = Array.isArray(lines) && lines.length && file && file !== "typed";
    const body = has
      ? `<p class="t-body-15-m" style="margin-top:8px">${esc(file)} · ${plural(lines.length, "line")}</p><div class="t-body-14 muted" style="margin-top:4px">${lines.slice(0, 3).map((l) => `<div>${esc(String(l).slice(0, 120))}</div>`).join("")}</div>`
      : `<p class="t-body-14 muted" style="margin-top:8px">You have not added a resume yet.</p>`;
    return panel("Your resume", `${body}<p class="t-body-14 muted" style="margin-top:8px">Stored on your account so it is here when you sign in. Delete it any time.</p>
      ${h.ui().reading ? `<p class="t-body-14 muted" style="margin-top:8px" role="status">Reading your resume…</p>` : ""}${h.ui().note ? `<p class="t-body-14" style="margin-top:8px" role="status">${esc(h.ui().note)}</p>` : ""}${err ? `<p class="t-body-14" style="margin-top:8px" role="alert">${esc(err)}</p>` : ""}
      <div class="row" style="margin-top:16px">${h.resumePick(has ? "Replace" : "Upload resume", has ? "" : "primary")}${has ? btn("Delete", { a: "resumedelask", cls: "ghost u" }) : ""}</div>`);
  }

  // Jobs page: the button, disabled until at least one filter is set.
  function saveSearchButton() {
    const none = !Object.keys(filtersOf(h.S())).length;
    return btn("Save this search", { a: "savesearch", dis: none || acct.busy });
  }

  // Today page: the offer to copy this browser's saved data. The check runs once per page load, and only
  // when there are saved jobs or applications to offer (session.hasLocalState sends nothing).
  function importBanner() {
    if (banner.state === "unknown") {
      banner.state = "checking";
      session.hasLocalState().then((yes) => { banner.state = yes ? "offer" : "none"; if (yes) h.render(); }).catch(() => { banner.state = "none"; });
    }
    if (banner.state === "offer" || banner.state === "copying") {
      const busy = banner.state === "copying";
      return `<div class="banner" role="region" aria-label="Copy saved data"><span class="t-body-14-m grow">${banner.error ? "Couldn’t copy them right now. Nothing was lost. Try again?" : "You have saved jobs and settings in this browser. Copy them to your account?"}</span>${btn(busy ? "Copying…" : "Copy them", { a: "importyes", cls: "primary", dis: busy })}${btn("Not now", { a: "importno", cls: "ghost", dis: busy })}</div>`;
    }
    if (banner.state === "done") return `<div class="banner" role="status"><span class="t-body-14-m grow">${esc(banner.message)}</span><button class="btn ghost sm" data-a="importno" aria-label="Dismiss">✕</button></div>`;
    return "";
  }

  const actions = {
    acctretry: () => { acct.failed = false; h.render(); },
    alertfreq: async (el) => {
      const next = el.dataset.v;
      if (acct.busy || !acct.me || next === acct.me.alertFrequency) return;
      acct.busy = true; acct.alertError = "";
      try { await api.send("PUT", "/api/me/alerts", { frequency: next }); acct.me.alertFrequency = next; h.toast("Job alerts saved."); }
      catch { acct.alertError = "Couldn’t save that. Your alerts are unchanged. Try again."; h.render(); }
      finally { acct.busy = false; }
    },
    searchdel: async (el) => {
      try { await api.send("DELETE", "/api/me/searches/" + encodeURIComponent(el.dataset.v)); acct.searches = acct.searches.filter((s) => s.id !== el.dataset.v); h.toast("Search removed."); }
      catch (e) { if (e.status === 404) { acct.searches = acct.searches.filter((s) => s.id !== el.dataset.v); h.render(); } else h.toast("Couldn’t remove that search. Try again."); }
    },
    savesearch: async () => {
      const filters = filtersOf(h.S());
      if (acct.busy || !Object.keys(filters).length) return;
      acct.busy = true; h.render();
      try {
        const saved = await api.send("POST", "/api/me/searches", { name: nameOf(filters), filters });
        if (acct.searches) acct.searches = [...acct.searches, saved];
        acct.busy = false; h.toast("Search saved. Manage it in Profile → Settings.");
      } catch (e) { acct.busy = false; h.toast(SEARCH_PROBLEMS[e.code] || "Couldn’t save the search. Try again."); }
    },
    acctexport: async () => {
      try { h.download("seekfolio-export.json", JSON.stringify(await api.get("/api/me/export"), null, 2), "application/json"); h.toast("Your data was downloaded."); }
      catch { h.toast("Couldn’t download your data. Try again."); }
    },
    acctdelask: () => {
      h.ui().modal = { type: "confirm", title: "Delete my account?", body: "This deletes your account, saved jobs, applications and saved searches, and signs you out. Data is removed after 7 days. It can’t be undone.", ok: "Delete my account", act: "acctdelete", id: "" };
      h.render();
    },
    resumedelask: () => {
      h.ui().modal = { type: "confirm", title: "Delete my resume?", body: "This removes the resume text stored on your account. Deleting your resume also withdraws your consent to store it. You can upload a new one any time.", ok: "Delete my resume", act: "resumedelete", id: "" };
      h.render();
    },
    resumedelete: () => {
      h.ui().modal = null; h.ui().fromServer = false; h.ui().note = ""; h.ui().resumeTick = false;
      Object.assign(h.S().onb, { file: false, resumeLines: null });
      h.sync.deleteResume(); h.toast("Resume deleted.");
    },
    acctdelete: async () => {
      h.ui().modal = null;
      try { await api.send("DELETE", "/api/me"); leave(); }
      catch { h.toast("Couldn’t delete your account. Nothing was changed. Try again."); }
    },
    signout: async () => {
      try { await api.send("POST", "/api/auth/logout"); leave(); }
      catch { h.toast("Couldn’t sign out. Try again."); }
    },
    noticeage: () => { notice.age = !notice.age; h.render(); },
    noticeterms: () => { notice.terms = !notice.terms; h.render(); },
    noticeaccept: async () => {
      if (notice.busy) return;
      notice.busy = true; notice.error = false; h.render();
      try { await h.sync.grant("terms"); } catch { notice.error = true; }
      notice.busy = false; h.render();
    },
    importno: () => { banner.state = "hidden"; h.render(); },
    importyes: async () => {
      if (banner.state !== "offer") return;
      banner.state = "copying"; banner.error = false; h.render();
      try {
        const r = await session.importLocalState(async () => true);
        if (r.status === "imported") {
          banner.state = "done";
          banner.message = `Copied ${plural(r.saved, "saved job")} and ${plural(r.applications, "application")} to your account.${r.skipped ? ` ${plural(r.skipped, "item")} could not be copied.` : ""}`;
        } else banner.state = "hidden"; // already copied, or nothing to copy
      } catch { banner.state = "offer"; banner.error = true; }
      h.render();
    },
  };

  return { settingsBlocks, saveSearchButton, importBanner, termsNotice, actions };
}
