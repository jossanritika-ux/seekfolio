// Pure logic for the portal prototype: the aperture at the top of the tank, the feed that
// pushes jobs in from the bottom, and the offers that rise out of the portal.
//
// No DOM, so tools/portal-sim.test.mjs can load this file directly. This is a separate module
// rather than an addition to bubbles-physics.js on purpose: bubbles-lab.js keeps importing an
// engine that has not changed at all.

const clamp = (v, lo, hi) => (v < lo ? lo : v > hi ? hi : v);

// The portal is an aperture spanning part of the top edge. `reach` is how far below it the
// suction is felt; `pull` and `lift` are accelerations in px/s².
export function createPortal({ y = 0, width = 320, centerX = 400, reach = 220, pull = 900, lift = 260 } = {}) {
  return { y, width, centerX, reach, pull, lift };
}

export const apertureHalf = (portal) => portal.width / 2;

// Suction. Near the portal a bubble is drawn toward the mouth and lifted into it; a bubble
// already lined up with the aperture is only lifted, never shoved sideways. Far below the
// portal nothing is felt at all, so the middle of the tank stays ordinary liquid.
export function funnelForce(body, portal) {
  const depth = body.y - portal.y;
  const t = 1 - clamp(depth / portal.reach, 0, 1);
  if (t <= 0) return { ax: 0, ay: 0 };
  const dx = portal.centerX - body.x;
  // How far outside the mouth this bubble's near edge sits.
  const outside = Math.max(0, Math.abs(dx) - apertureHalf(portal) + body.r);
  const ax = outside > 0 ? Math.sign(dx) * portal.pull * t * Math.min(1, outside / apertureHalf(portal)) : 0;
  return { ax, ay: -portal.lift * t };
}

// Absorbed once the bubble's top edge has crossed the portal line while lined up with the
// mouth. A bubble that reaches the top off to one side is not eaten — the funnel brings it in.
export function absorbed(body, portal) {
  return body.y - body.r <= portal.y && Math.abs(portal.centerX - body.x) <= apertureHalf(portal);
}

// Feed: "jobs in from boards". Fractional time is carried, so a rate of 2.5/s is honoured
// across frames instead of being rounded away every frame.
export function createFeed(ratePerSec = 1.5) {
  return { rate: ratePerSec, carry: 0 };
}

export function setFeedRate(feed, ratePerSec) {
  feed.rate = Math.max(0, ratePerSec);
  return feed;
}

// How many jobs should enter during this slice of time.
export function dueCount(feed, dt) {
  if (feed.rate <= 0) return 0;
  feed.carry += Math.max(0, dt) * feed.rate;
  const n = Math.floor(feed.carry);
  feed.carry -= n;
  return n;
}

// Where a job enters: along the bottom, spread across the aperture's width so the column
// reads as a single stream rising into the portal.
export function entryPoint(portal, height, r, spread = 0.8, rand = Math.random) {
  const half = apertureHalf(portal) * spread;
  return { x: portal.centerX + (rand() * 2 - 1) * half, y: height + r };
}

// An offer leaves the portal travelling up and fades as it goes.
export function createOffer({ id, kind = "Offer", title = "", company = "", x = 0, y = 0 }) {
  return { id, kind, title, company, x, y, age: 0, opacity: 1 };
}

// Advances offers and returns only the ones still alive. Pure in the sense that matters here:
// no DOM, no globals, deterministic for a given input.
export function stepOffers(offers, dt, { speed = 54, life = 3 } = {}) {
  const kept = [];
  for (const o of offers) {
    o.age += dt;
    o.y -= speed * dt;
    o.opacity = Math.max(0, 1 - o.age / life);
    if (o.age < life) kept.push(o);
  }
  return kept;
}

// The label an offer card shows: "Offer · Senior Product Designer · Figma".
export function offerLabel(offer) {
  return [offer.kind, offer.title, offer.company].filter(Boolean).join(" · ");
}

// Simulated outcomes. Interviews are common, offers rarer — enough variety to read as a
// pipeline without pretending any of it came from a real system.
const KINDS = [["Interview", 3], ["Screen", 2], ["Offer", 1]];

export function pickKind(rand = Math.random) {
  const total = KINDS.reduce((s, [, w]) => s + w, 0);
  let r = rand() * total;
  for (const [kind, w] of KINDS) {
    r -= w;
    if (r < 0) return kind;
  }
  return KINDS[0][0];
}

// Groups API jobs by company, counting only the last 7 days, and keeps a few real titles per
// company for the offer cards to name. bubbles-lab.js has its own narrower version of this;
// it is deliberately left alone as the comparison baseline, so this one lives here with tests.
export function groupJobs(jobs, { now = Date.now(), days = 7, limit = 60, titles = 6 } = {}) {
  const window = days * 24 * 60 * 60 * 1000;
  const by = new Map();
  for (const j of jobs) {
    const company = typeof j.company === "string" ? j.company.trim() : "";
    if (!company) continue;
    const s = String(j.posted || "");
    if (!s) continue;
    const t = new Date(/^\d{4}-\d{2}-\d{2}$/.test(s) ? `${s}T00:00:00` : s).getTime();
    if (Number.isNaN(t) || now - t > window || t > now + 60_000) continue;
    const row = by.get(company) || { company, count: 0, domain: "", titles: [] };
    row.count++;
    if (!row.domain && typeof j.logoDomain === "string") row.domain = j.logoDomain;
    const title = typeof j.title === "string" ? j.title.trim() : "";
    if (title && row.titles.length < titles && !row.titles.includes(title)) row.titles.push(title);
    by.set(company, row);
  }
  return [...by.values()].sort((a, b) => b.count - a.count).slice(0, limit);
}

// Static diagram for prefers-reduced-motion: three labelled bands, bottom-in to top-out.
// Fractions of the container height, so the caller only needs to multiply.
export function diagramBands() {
  return [
    { key: "out", label: "Offers out", from: 0, to: 0.22 },
    { key: "portal", label: "The portal", from: 0.22, to: 0.34 },
    { key: "tank", label: "Jobs floating up", from: 0.34, to: 0.82 },
    { key: "in", label: "Jobs in from boards", from: 0.82, to: 1 },
  ];
}
