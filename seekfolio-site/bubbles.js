// Job bubbles: two rows that drift in opposite directions and loop.
// Pauses on hover, keyboard focus, touch or the Pause button, and stays still if motion is reduced.
const still = matchMedia("(prefers-reduced-motion: reduce)");
let paused = still.matches, popped = false, timer = null, last = 0, drag = null, dragged = false;
const pos = [0, 0], set = [null, null], held = [0, 0];

// `age` moved to job-fields.js (no DOM there); still exported here for the code and tests that import it from this file.
export { age } from "./job-fields.js";

export function bubbles(items, { esc, mono, ready, span, note = "" }) {
  const head = (extra) => `<section class="bubbles" aria-label="Jobs from the ${esc(span)}"><div class="row between"><h2 class="t-heading-20">Popping up now <span class="t-body-14 muted">· ${esc(span)}</span></h2>${extra}</div>${note ? `<p class="bubble-note t-body-14 muted">${esc(note)}</p>` : ""}`;
  if (!items.length) return ready ? `${head("")}<p class="bubble-none t-body-14 muted">No postings in the last 7 days. <a class="link" href="#/jobs">See all jobs</a></p></section>` : "";
  // Two rows when there is enough to fill them. A short list repeats so the row can keep scrolling.
  const split = items.length >= 8 ? [items.filter((_, i) => i % 2 === 0), items.filter((_, i) => i % 2 === 1)] : [items];
  const rows = split.map((r) => { let list = r; while (list.length < 8) list = list.concat(r); return list; });
  const pay = (s) => (s ? `$${Math.round(s.min / 1000)}k–$${Math.round(s.max / 1000)}k` : "");
  const bubble = (j, i, copy) => `<button class="bubble ${popped || copy ? "" : "pop"}" style="animation-delay:${i * 90}ms" data-a="liveopen" data-v="${esc(j.id)}" ${copy ? 'tabindex="-1" aria-hidden="true"' : ""}>
    ${mono(j.company.slice(0, 2).toUpperCase(), j.company, j.logoDomain)}<span class="bubble-text"><b>${esc(j.title)}</b><span>${esc([j.company, pay(j.salary)].filter(Boolean).join(" · "))}</span></span></button>`;
  timer ||= setTimeout(() => { popped = true; }, 2000); // pop in once, not on every redraw
  return `${head(`<button class="btn ghost sm" data-a="bubblepause">${paused ? "Play" : "Pause"}</button>`)}
    ${rows.map((r, n) => `<div class="bubble-rail" data-rail="${n}">${r.map((j, i) => bubble(j, i * 2 + n, false)).join("")}${r.map((j, i) => bubble(j, i, true)).join("")}</div>`).join("")}</section>`;
}

export const togglePause = () => { paused = !paused; return paused; };

// Keeps each rail where it was after the page is redrawn.
export function restoreRails() {
  document.querySelectorAll("[data-rail]").forEach((el) => { const n = +el.dataset.rail; el.scrollLeft = pos[n]; set[n] = el.scrollLeft; });
}

function frame(now) {
  const dt = Math.min(now - last, 50);
  last = now;
  document.querySelectorAll("[data-rail]").forEach((el) => {
    const n = +el.dataset.rail, copy = el.children[el.children.length / 2];
    if (!copy) return;
    const loop = copy.offsetLeft - el.children[0].offsetLeft; // width of one full set
    if (set[n] !== null && Math.abs(el.scrollLeft - set[n]) > 1.5) { pos[n] = el.scrollLeft; held[n] = now + 1500; } // you scrolled it
    const hold = paused || held[n] > now || drag?.el === el || el.matches(":hover, :focus-within");
    if (hold) pos[n] = el.scrollLeft;
    else pos[n] += (n ? -1 : 1) * dt * 0.035;
    if (loop > el.clientWidth) { if (pos[n] >= loop) pos[n] -= loop; else if (pos[n] <= 0) pos[n] += loop; }
    if (!hold || Math.abs(el.scrollLeft - pos[n]) > 1.5) el.scrollLeft = pos[n];
    set[n] = el.scrollLeft;
  });
  requestAnimationFrame(frame);
}
requestAnimationFrame(frame);

// Drag with a mouse (touch and trackpads scroll on their own).
document.addEventListener("pointerdown", (e) => {
  const el = e.target.closest("[data-rail]");
  dragged = false;
  if (el && e.pointerType === "mouse") drag = { el, x: e.clientX, from: el.scrollLeft };
});
document.addEventListener("pointermove", (e) => {
  if (!drag) return;
  const d = e.clientX - drag.x;
  if (Math.abs(d) > 5) dragged = true;
  if (!dragged) return;
  const n = +drag.el.dataset.rail;
  drag.el.scrollLeft = drag.from - d;
  pos[n] = set[n] = drag.el.scrollLeft;
});
document.addEventListener("pointerup", () => { drag = null; });
// A drag should not open the job under the pointer.
document.addEventListener("click", (e) => {
  if (dragged && e.target.closest("[data-rail]")) { e.stopPropagation(); e.preventDefault(); dragged = false; }
}, true);
