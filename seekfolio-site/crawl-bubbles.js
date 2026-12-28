// The Today page's bubble row (replaces the sliding "Popping up now" row). Company logos for the newest matching
// jobs rise in the login page's bubble look, using the same physics engine (imported, not forked). While an
// emergency crawl runs for this account the row polls GET /api/me/crawl-status every 4 seconds and adds one bubble
// per board as it finishes, with a small "Finding jobs for you" caption. Polling stops at DONE, FAILED or NONE.
//
// Progressive enhancement: html() is a complete static row (the same logos in a wrapped line), which is also what
// shows with script off or prefers-reduced-motion. mount() only upgrades it. The stage has one fixed height in
// every mode, so nothing below it moves. The row is decorative: the stage is a single image with a text label.
import { logoImg } from "./logos.js";
import { FIXED_DT, addBody, advance, createWorld, radiusFor } from "./bubbles-physics.js";

export const STAGE_HEIGHT = 144; // px, the height of the two old rails; fixed so the page never shifts
export const POLL_MS = 4000;
const MAX_FAILS = 3, MAX_BOARDS = 24, BASE_R = { min: 16, max: 26 }, SPAWN_MS = 120, IDLE_MS = 3000, GOLDEN = 0.618033988749895;
const ACTIVE = new Set(["QUEUED", "RUNNING"]);

export function createCrawlRow({ api, esc, reduced = () => matchMedia("(prefers-reduced-motion: reduce)").matches,
  raf = (f) => requestAnimationFrame(f), caf = (h) => cancelAnimationFrame(h),
  setT = (f, ms) => setTimeout(f, ms), clearT = (h) => clearTimeout(h), now = () => Date.now() } = {}) {
  const st = { items: [], titles: true, boards: [], active: false, timer: null, fails: 0, inflight: false, lastCheck: 0, root: null,
    world: null, raf: 0, last: 0, queue: [], spawnAt: 0, idleAt: 0, lane: 0.3, seq: 0 };

  const label = () => { const n = st.items.length + st.boards.length; return `${n} recent ${n === 1 ? "job" : "jobs"}${st.titles ? " matching your titles" : ""}`; };
  const initials = (c) => String(c || "?").slice(0, 2).toUpperCase();
  const caption = () => (st.active ? `<span class="crawl-caption t-body-14 muted" data-crawl-caption role="status">Finding jobs for you</span>` : `<span class="crawl-caption t-body-14 muted" data-crawl-caption role="status"></span>`);
  const bubble = (company, logoDomain, id, title) => `<span class="crawl-bubble"${id ? ` data-a="liveopen" data-v="${esc(id)}"` : ""} data-company="${esc(company)}" title="${esc(title || company)}">${logoImg(company, logoDomain) || `<span class="initials">${esc(initials(company))}</span>`}</span>`;

  // The whole row as markup. `items` are the newest matching jobs (id, company, title, logoDomain).
  // `note` says what a wider step dropped; `titles: false` when the items are not limited to your titles.
  function html(items, { span, ready, note = "", titles = true }) {
    st.items = items.slice(0, 24); st.titles = titles;
    const head = `<div class="row between"><h2 class="t-heading-20">Popping up now <span class="t-body-14 muted">· ${esc(span)}</span></h2>${caption()}</div>${note ? `<p class="bubble-note t-body-14 muted">${esc(note)}</p>` : ""}`;
    const none = !st.items.length && !st.boards.length;
    const inner = none
      ? (ready ? `<p class="bubble-none t-body-14 muted">No postings in the last 7 days. <a class="link" href="#/jobs">See all jobs</a></p>` : "")
      : st.items.map((j) => bubble(j.company, j.logoDomain, j.id, `${j.title} · ${j.company}`)).join("") + st.boards.map((b) => bubble(b.company, b.logoDomain, "", b.company)).join("");
    return `<section class="bubbles" data-crawlrow aria-label="Jobs from the ${esc(span)}">${head}<div class="crawl-stage${none ? " empty" : ""}" data-crawl-stage style="height:${STAGE_HEIGHT}px" role="img" aria-label="${esc(label())}">${inner}</div></section>`;
  }

  // ---- animation (same engine as the login page; bodies rise from the bottom and settle against the top) ----
  const place = (b) => { b.node.style.transform = `translate(${Math.round(b.x - b.r)}px, ${Math.round(b.y - b.r)}px)`; };
  function admit(el) {
    const w = st.world, r = radiusFor(1, { ...BASE_R, maxCount: 1 });
    st.lane = (st.lane + GOLDEN) % 1;
    const body = addBody(w, { id: `b${st.seq++}`, count: 1, r, x: r + st.lane * Math.max(0, w.width - r * 2), y: w.height - r, vy: -60 });
    el.style.width = el.style.height = `${r * 2}px`;
    body.node = el;
    st.stage.append(el);
    place(body);
  }
  function loop(t) {
    st.raf = raf(loop);
    const dtMs = st.last ? Math.min(t - st.last, 250) : 16;
    st.last = t;
    if (st.queue.length && t >= st.spawnAt) { admit(st.queue.shift()); st.spawnAt = t + SPAWN_MS; st.idleAt = t + IDLE_MS; }
    advance(st.world, dtMs, FIXED_DT);
    st.world.bodies.forEach(place);
    if (!st.queue.length && t > st.idleAt) { caf(st.raf); st.raf = 0; } // settled: stop scheduling frames
  }
  function wake() { if (st.world && !st.raf) { st.last = 0; st.idleAt = Infinity; st.raf = raf(loop); } }
  function halt() { if (st.raf) caf(st.raf); st.raf = 0; st.world = null; st.queue = []; }

  function upgrade(stage) {
    const width = Math.round(stage.clientWidth || 0);
    if (reduced() || width <= 0) return; // static row stays as authored
    stage.classList.add("live");
    st.stage = stage;
    st.world = createWorld({ width, height: STAGE_HEIGHT, buoyancy: 210, gravity: 34, restitution: 0.02 });
    st.queue = [...stage.querySelectorAll(".crawl-bubble")];
    st.queue.forEach((el) => el.remove());
    st.spawnAt = 0; st.idleAt = Infinity;
    wake();
  }

  // ---- polling ----
  function addBoard(b) {
    if (!b || typeof b.company !== "string" || !b.company || st.boards.some((x) => x.company === b.company) || st.boards.length >= MAX_BOARDS) return;
    st.boards.push({ company: b.company, logoDomain: typeof b.logoDomain === "string" ? b.logoDomain : "" });
    const root = st.root;
    if (!root?.isConnected) return;
    const stage = root.querySelector("[data-crawl-stage]");
    stage.classList.remove("empty");
    stage.querySelector(".bubble-none")?.remove();
    const tpl = document.createElement("template");
    tpl.innerHTML = bubble(b.company, b.logoDomain, "", b.company); // escaped above; the logo comes from logoImg's whitelist
    const el = tpl.content.firstElementChild;
    if (st.world) { st.queue.push(el); wake(); } else stage.append(el);
    stage.setAttribute("aria-label", label());
  }
  function setActive(on) {
    st.active = on;
    const cap = st.root?.querySelector("[data-crawl-caption]");
    if (cap) cap.textContent = on ? "Finding jobs for you" : "";
  }
  async function check() {
    st.timer = null;
    if (st.inflight) return;
    st.inflight = true; st.lastCheck = now();
    let r = null;
    try { r = await api.get("/api/me/crawl-status", { quiet: true }); st.fails = 0; } catch { st.fails++; }
    st.inflight = false;
    if (!st.polling) return; // left the page while the request was out
    if (r && typeof r === "object") {
      (Array.isArray(r.boards) ? r.boards : []).forEach(addBoard);
      setActive(ACTIVE.has(r.status));
      if (!st.active) { st.polling = false; return; } // DONE, FAILED or NONE: stop
    } else if (st.fails >= MAX_FAILS) { setActive(false); st.polling = false; return; }
    st.timer = setT(check, POLL_MS);
  }

  // Called after every render. `root` is the row's section, or null when the page has no row.
  function mount(root, { poll = false } = {}) {
    halt();
    st.root = root;
    if (!root) { if (st.timer) clearT(st.timer); st.timer = null; st.polling = false; return; }
    upgrade(root.querySelector("[data-crawl-stage]"));
    if (!poll) return;
    if (st.polling) return; // already running; the timer carries on against the new root
    if (now() - st.lastCheck < POLL_MS && st.lastCheck) return; // a render soon after a finished check does not ask again
    st.polling = true; st.fails = 0;
    check();
  }

  return { html, mount, state: st };
}
