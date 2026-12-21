/* Hero prototype only. The page's CSP allows no inline script, so the behaviour this page
   needs lives here: the "Watch the tour" dialog, and starting the animated hero panel.

   The panel ships as a still screenshot and is upgraded by hero-panel.js, which plays the
   clip in the panel and runs the job bubbles below it and the figure above it, and declines
   to start under prefers-reduced-motion. Everything else on the page, including sign-in and
   the tour, works with script disabled. */
import { startHeroPanel } from "./hero-panel.js";

const dialog = document.getElementById("tour");
const openBtn = document.getElementById("tour-open");
const closeBtn = document.getElementById("tour-close");
const tourVideo = document.getElementById("tour-video");

/* ---------- Tour dialog ---------- */
if (dialog && openBtn && closeBtn && tourVideo) {
  openBtn.addEventListener("click", () => {
    dialog.showModal(); // moves focus to the close button (autofocus)
    tourVideo.currentTime = 0;
    tourVideo.play().catch(() => {});
  });

  closeBtn.addEventListener("click", () => dialog.close());

  // Fires for the close button and for Escape, which <dialog> handles natively.
  dialog.addEventListener("close", () => {
    tourVideo.pause();
    openBtn.focus();
  });
}

/* ---------- Animated hero panel ---------- */
// Returns null and leaves the screenshot in place when motion is reduced.
startHeroPanel();
