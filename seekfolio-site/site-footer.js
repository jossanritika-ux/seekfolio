// The legal link row shown under every page: the five public documents and a contact link.
// One list, used by the signed-in app (app.js, company.js) and by tools/build-legal.mjs for the
// generated document pages, so the row cannot drift between them.
export const LEGAL_LINKS = [
  ["Terms", "/terms.html"],
  ["Privacy", "/privacy.html"],
  ["Cookies", "/cookies.html"],
  ["Takedown", "/takedown.html"],
  ["Subprocessors", "/subprocessors.html"],
  ["Contact", "mailto:privacy@seekfolio.org"],
];

export const footerHtml = () =>
  `<footer class="site-footer t-caption-12"><nav aria-label="Legal">${LEGAL_LINKS.map(([label, href]) => `<a href="${href}">${label}</a>`).join('<span aria-hidden="true"> · </span>')}</nav></footer>`;
