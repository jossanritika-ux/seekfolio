/* Hero prototype only. The page's CSP allows no inline script, so the one piece
   of behaviour this page needs lives here: the "Watch the tour" dialog — open,
   close, and pause on close.

   The hero panel is a still image, so there is nothing to autoplay and no
   reduced-motion handling to do. Everything else on the page works with script
   disabled. */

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
