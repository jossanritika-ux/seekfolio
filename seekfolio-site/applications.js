// A signed-in account's applications, kept on the server (/api/me/applications, StateController). The sample
// account and the local dev user never call this: their applications stay in this browser.
//
// The server keeps three fields per application (StateValidator): `jobId`, `status` (a letter, then letters,
// spaces, "_" or "-", at most 40) and `timeline` (an array of at most 200 entries). The page's application is
// richer, so everything else travels inside the timeline as typed entries:
//   { type: "job", title, company, resume }        the job and the resume used (first entry)
//   { type: "event", at, text }                    one timeline row; `at` is an ISO timestamp
//   { type: "message", at, to, text }              one message sent
// The server's id (a UUID it makes) is kept on the page's application as `serverId`, so later PUT and DELETE use it.
//
// Failures: a new application or a change that the server does not take stays on the page, is marked (`unsent` or
// `dirty`) and is sent again with the next change to it or on the next page load; a toast says so. A removal that
// fails is undone on the page, so the page never hides something the account still holds.

const STATUSES = ["Waiting", "Replied", "Interview", "Rejected", "No reply"];
// What the first copy of old data (session.js importLocalState) sent: an applied job, before applications had a
// status of their own. "progress" and "opened" were jobs only opened, not applications, and are not shown.
const OLD_APPLIED = "applied";
const MAX_TIMELINE = 200, MAX_TEXT = 2000;
const text = (v, max = MAX_TEXT) => (typeof v === "string" ? v.replaceAll("\u0000", "").slice(0, max) : "");

export const isIso = (v) => typeof v === "string" && /^\d{4}-\d\d-\d\dT/.test(v) && !Number.isNaN(Date.parse(v));
// An ISO timestamp as a short date in the reader's locale ("Dec 27"), with the year when it is not this year.
// Anything else (the sample account's "Dec 4") is shown as it is.
export function shortDate(v, now = new Date()) {
  if (!isIso(v)) return v;
  const d = new Date(v);
  return d.toLocaleDateString(undefined, { month: "short", day: "numeric", ...(d.getFullYear() !== now.getFullYear() ? { year: "numeric" } : {}) });
}
export const daysSince = (iso, now = Date.now()) => (isIso(iso) ? Math.max(0, Math.floor((now - Date.parse(iso)) / 864e5)) : 0);
export const jobIdOf = (app) => String(app.id).replace(/-app$/, "");

// The page's application as the server's POST body.
export function toServer(app) {
  const rows = [
    ...(app.timeline || []).filter(Array.isArray).map(([at, t]) => ({ type: "event", at: text(at), text: text(t) })),
    ...(app.messages || []).filter(Array.isArray).map(([at, to, t]) => ({ type: "message", at: text(at), to: text(to), text: text(t) })),
  ].slice(-(MAX_TIMELINE - 1));
  return { jobId: jobIdOf(app), status: app.status, timeline: [{ type: "job", title: text(app.title), company: text(app.company), resume: text(app.resume) }, ...rows] };
}
// The PUT body: the server keeps the job id.
export const changeOf = (app) => { const { status, timeline } = toServer(app); return { status, timeline }; };

// One application the server answered with, as the page shows it; null for something that is not one.
// `lookup(jobId)` may name a job the page has loaded, for applications sent without their job's details.
export function fromServer(row, lookup = () => null, now = Date.now()) {
  if (!row || typeof row.id !== "string" || typeof row.jobId !== "string") return null;
  const status = STATUSES.includes(row.status) ? row.status : row.status === OLD_APPLIED ? "Waiting" : null;
  if (!status) return null;
  const t = Array.isArray(row.timeline) ? row.timeline.filter((e) => e && typeof e === "object") : [];
  const job = t.find((e) => e.type === "job") || {}, known = lookup(row.jobId) || {};
  const timeline = t.filter((e) => e.type === "event" && typeof e.text === "string").map((e) => [text(e.at), e.text]);
  if (!timeline.length) timeline.push([text(row.createdAt), "Applied"]);
  const messages = t.filter((e) => e.type === "message" && typeof e.text === "string").map((e) => [text(e.at), text(e.to), e.text]);
  const company = text(job.company) || text(known.company) || "Company not known", title = text(job.title) || text(known.title) || "Job";
  const appliedAt = isIso(timeline[0][0]) ? timeline[0][0] : text(row.createdAt);
  return { id: row.jobId + "-app", serverId: row.id, mono: company.slice(0, 2).toUpperCase(), title, company, day: daysSince(appliedAt, now), status,
    resume: text(job.resume) || "Original", timeline, messages, appliedAt, full: !!job.type };
}

// `api` is api.js's client, `toast(message)` tells the user, `changed()` keeps the page's state (after an id
// arrives), `restore(app, index)` puts back an application whose removal failed.
export function createAppSync({ api, toast = () => {}, changed = () => {}, restore = () => {}, now = () => Date.now() }) {
  const queues = new Map(); // one chain of writes per application, so a change waits for the POST that gives its id

  const enqueue = (app, job) => {
    const run = (queues.get(app.id) || Promise.resolve()).then(job, job);
    queues.set(app.id, run);
    return run;
  };

  async function write(app) {
    if (app.serverId) {
      try { await api.send("PUT", "/api/me/applications/" + encodeURIComponent(app.serverId), changeOf(app)); delete app.dirty; changed(); return; }
      catch (e) {
        if (e.status !== 404) { app.dirty = true; changed(); toast("Couldn’t save that change to your account. It will be tried again."); return; }
        delete app.serverId; // removed elsewhere: sent again as new
      }
    }
    try {
      const saved = await api.send("POST", "/api/me/applications", toServer(app));
      if (saved && typeof saved.id === "string") app.serverId = saved.id;
      delete app.unsent; delete app.dirty; changed();
    } catch (e) {
      app.unsent = true; changed();
      toast(e.code === "limit_reached" ? "Your account holds 500 applications, the most it can. This one is kept in this browser only." : "Couldn’t save this application to your account. It will be tried again.");
    }
  }

  // A new application, or a change to one (status, timeline, messages): sent now, in order.
  const save = (app) => enqueue(app, () => write(app));

  // A removal: the page has already dropped it; if the server keeps it, it comes back with a toast.
  const remove = (app, index) => enqueue(app, async () => {
    if (!app.serverId) return;
    try { await api.send("DELETE", "/api/me/applications/" + encodeURIComponent(app.serverId)); }
    catch (e) {
      if (e.status === 404) return; // already gone
      restore(app, index); changed(); toast("Couldn’t remove it from your account. Try again.");
    }
  });

  // On sign-in: the account's applications, merged with this browser's. A local application with no server id is
  // sent once (its job is not on the account yet), then holds the id, so it is never sent again. One whose job the
  // account already has is not sent again: the account's copy is shown, filled in from this browser's when the
  // account's was copied without its details. One with an id the account does not have was removed elsewhere, or
  // belongs to someone else who used this browser, and is dropped.
  function load(local, rows, { userId, lookup } = {}) {
    const server = (Array.isArray(rows) ? rows : []).map((r) => fromServer(r, lookup, now())).filter(Boolean);
    const byJob = new Map(server.map((a) => [jobIdOf(a), a]));
    const out = [...server], send = [];
    for (const a of Array.isArray(local) ? local : []) {
      if (!a || typeof a.id !== "string" || (a.owner && a.owner !== userId)) continue;
      const mine = byJob.get(jobIdOf(a));
      if (mine) {
        if (a.serverId === mine.serverId && a.dirty) { Object.assign(mine, { ...a, serverId: mine.serverId }); send.push(mine); }
        else if (!mine.full && !a.serverId) { Object.assign(mine, { ...a, serverId: mine.serverId, full: true }); send.push(mine); }
        continue;
      }
      if (a.serverId) continue;
      const copy = { ...a, owner: userId };
      out.push(copy); send.push(copy);
    }
    for (const a of out) delete a.full;
    out.sort((x, y) => String(y.appliedAt || y.timeline?.[0]?.[0] || "").localeCompare(String(x.appliedAt || x.timeline?.[0]?.[0] || "")));
    for (const a of send) save(a);
    return out;
  }

  return { load, save, remove, idle: () => Promise.all([...queues.values()]) };
}
