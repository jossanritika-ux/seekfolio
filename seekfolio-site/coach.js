// A short tour of the demo's sign-in page: the page is shaded, one thing at a time is lit, and Next moves on.
// It also gives the sleeping API time to wake before the visitor asks for a sign-in link.
const SEEN = "seekfolio-coach-seen";

const STEPS = [
  [".hero-title", "Welcome to SeekFolio", "A job search demo that shows which roles fit you. Here is what you can try."],
  [".hero-panel", "Start with your fit rules", "Say what you want: job title, level, location and salary."],
  [".hero-panel", "See what fits, then track it", "Each job shows which rules it meets. Save the ones you like and keep track of your applications."],
  ["#tour-open", "Prefer to watch?", "This plays a short video tour."],
  ["#email-form", "Sign in to try it", "Enter your email and we will send you a link. The server may take up to two minutes to wake."],
];

const GAP = 8, EDGE = 16;

export function startCoach(doc = document, storage = globalThis.localStorage) {
  try { if (storage.getItem(SEEN)) return; } catch { /* no storage: show it */ }
  const steps = STEPS.filter(([selector]) => doc.querySelector(selector)?.getClientRects().length);
  if (!steps.length) return;

  const dialog = doc.createElement("dialog");
  dialog.className = "coach";
  dialog.setAttribute("aria-labelledby", "coach-title");
  dialog.setAttribute("aria-describedby", "coach-text");
  dialog.innerHTML = `<div class="coach-hole" aria-hidden="true"></div>
    <div class="coach-card">
      <p class="eyebrow" id="coach-count"></p>
      <h2 class="t-heading-16" id="coach-title"></h2>
      <p class="t-body-14" id="coach-text" aria-live="polite"></p>
      <div class="coach-actions"><button class="btn sm ghost u" type="button" id="coach-skip">Skip</button><button class="btn sm primary" type="button" id="coach-next"></button></div>
    </div>`;
  doc.body.append(dialog);
  const hole = dialog.querySelector(".coach-hole"), card = dialog.querySelector(".coach-card"), next = dialog.querySelector("#coach-next");
  const view = doc.defaultView;
  let at = 0;

  // Light the target and put the card below it, else above it, else along the bottom of the screen.
  const place = () => {
    const r = doc.querySelector(steps[at][0]).getBoundingClientRect();
    Object.assign(hole.style, { top: `${r.top - GAP}px`, left: `${r.left - GAP}px`, width: `${r.width + 2 * GAP}px`, height: `${r.height + 2 * GAP}px` });
    const h = card.offsetHeight, w = card.offsetWidth;
    const below = r.bottom + GAP + EDGE, above = r.top - GAP - EDGE - h;
    const top = below + h <= view.innerHeight - EDGE ? below : above >= EDGE ? above : view.innerHeight - h - EDGE;
    card.style.top = `${top}px`;
    card.style.left = `${Math.min(Math.max(EDGE, r.left), view.innerWidth - w - EDGE)}px`;
  };
  const show = () => {
    const [selector, title, text] = steps[at];
    dialog.querySelector("#coach-count").textContent = `${at + 1} of ${steps.length}`;
    dialog.querySelector("#coach-title").textContent = title;
    dialog.querySelector("#coach-text").textContent = text;
    next.textContent = at === steps.length - 1 ? "Sign in" : "Next";
    doc.querySelector(selector).scrollIntoView({ block: "center" });
    place();
  };

  // Close, Skip and Escape all end here.
  dialog.addEventListener("close", () => {
    try { storage.setItem(SEEN, "1"); } catch { /* shown again next time */ }
    view.removeEventListener("resize", place);
    view.removeEventListener("scroll", place);
    dialog.remove();
    const email = doc.getElementById("email");
    email?.scrollIntoView({ block: "center" });
    email?.focus({ preventScroll: true });
  });
  next.addEventListener("click", () => { if (at === steps.length - 1) return dialog.close(); at += 1; show(); });
  dialog.querySelector("#coach-skip").addEventListener("click", () => dialog.close());
  view.addEventListener("resize", place);
  view.addEventListener("scroll", place, { passive: true });

  dialog.showModal();
  show();
  next.focus();
}
