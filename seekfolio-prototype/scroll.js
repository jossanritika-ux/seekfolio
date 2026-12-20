// Header hides while you scroll down and returns as soon as you scroll up. A button jumps back to the top.
// The state lives on <html> and the button on <body>, so both survive app re-renders.
const root = document.documentElement;
const top = document.createElement("button");
top.type = "button";
top.className = "to-top";
top.hidden = true;
top.setAttribute("aria-label", "Back to top");
top.title = "Back to top";
top.innerHTML = '<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" d="M12 19V5M6 11l6-6 6 6"/></svg>';
document.body.appendChild(top);

let last = window.scrollY;
function update() {
  const y = Math.max(0, window.scrollY);
  top.hidden = y < 400;
  if (y <= 64) root.classList.remove("hdr-off");
  else if (Math.abs(y - last) < 6) return; // ignore jitter; small moves add up
  else root.classList.toggle("hdr-off", y > last);
  last = y;
}
window.addEventListener("scroll", update, { passive: true });

top.addEventListener("click", (e) => {
  e.stopPropagation();
  const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
  window.scrollTo({ top: 0, behavior: still ? "auto" : "smooth" });
  document.querySelector(".header .logo")?.focus({ preventScroll: true }); // keep keyboard focus at the top
});
update();
