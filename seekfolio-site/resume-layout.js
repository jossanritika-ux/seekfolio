// How a resume's text lines are laid out on the page: what each line is (name, headline, contact, heading, role,
// bullet, text), a repair for lines stored before the PDF line-merge fix, and the markup for the preview and downloads.
// Pure: no DOM, no state. The layout is SeekFolio's own; the words are the user's, unchanged.

const ENDS_SENTENCE = /[.:;!?]["'”’)\]]*$/;
const GLYPH = /^\s*([•◦▪▫●○■□‣⁃∙·])\s*/;
const DASH = /^\s*([*–—-]|\d{1,2}[.)])\s+/;
const MONTH = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?";
const WHEN = `(?:(?:${MONTH}|\\d{1,2}/)\\s*)?(?:19|20)\\d\\d`;
// "Sep 2026 – Present", "2019 - 2022", "Jul 2024 – Aug 2025", "03/2020 to now"; or a lone year at the end of a "|" line.
const RANGE = new RegExp(`${WHEN}\\s*(?:[-–—]|to)\\s*(?:${WHEN}|present|current|now|today)\\b`, "i");
const DATES_AT_END = new RegExp(`(\\s*(?:[|,·–—-]\\s*)?)(\\(?${WHEN}(?:\\s*(?:[-–—]|to)\\s*(?:${WHEN}|present|current|now|today))?\\)?)\\s*$`, "i");
const SECTION = /\b(summary|profile|objective|about|experience|employment|work history|education|skills|projects|certifications?|licenses|awards|honors|achievements|publications|volunteer(?:ing)?|languages|interests|leadership|tools|training|courses|references)\b/i;
const CONTACT = /@|https?:|www\.|linkedin|github\.|\+?\d[\d ().-]{6,}\d|\b[a-z0-9-]+\.(?:com|org|net|io|dev|design|co|me|app|ai)\b/i;

export const bulletOf = (l) => (GLYPH.exec(l) || DASH.exec(l) || [])[0] || "";
const words = (l) => l.trim().split(/\s+/).length;
const isRole = (l) => RANGE.test(l) || (/\|/.test(l) && DATES_AT_END.test(l));
const isHeading = (l) => {
  const t = l.trim();
  if (!t || t.length > 40 || words(t) > 5 || ENDS_SENTENCE.test(t) || /[,|@\d]/.test(t)) return false;
  const caps = /[A-Z]{2}/.test(t) && t === t.toUpperCase();
  const title = t.split(/\s+/).every((w) => /^[A-Z&]/.test(w) || /^(?:and|of|the|for|&)$/.test(w));
  return SECTION.test(t) ? caps || title : caps && t.length >= 3;
};
const isName = (l) => /^[\p{L}][\p{L}.'’ -]{1,39}$/u.test(l.trim()) && words(l) <= 5 && !SECTION.test(l);

// One kind per line: "name" | "headline" | "contact" | "heading" | "role" | "bullet" | "text" (blank lines are "text").
// `name: false` says the lines start below the name (the sample resume shows its name apart).
export function classify(lines, { name = true } = {}) {
  const kinds = [];
  let top = true, first = -1;
  lines.forEach((raw, i) => {
    const l = String(raw ?? "").trim();
    let k = "text";
    if (!l) { kinds.push(k); return; }
    if (first < 0) first = i;
    if (top && i !== first && isHeading(l) && SECTION.test(l)) top = false;
    if (name && i === first && isName(l)) k = "name";
    else if (top && kinds[i - 1] === (name ? "name" : undefined) && l.length <= 80 && !CONTACT.test(l) && !ENDS_SENTENCE.test(l) && (l === l.toUpperCase() || /[|·]/.test(l) || words(l) <= 6)) k = "headline";
    else if (top && CONTACT.test(l) && l.length <= 160) k = "contact";
    else if (!top && bulletOf(l)) k = "bullet";
    else if (isHeading(l)) k = "heading";
    else if (isRole(l)) k = "role";
    else if (bulletOf(l)) k = "bullet";
    kinds.push(k);
  });
  return kinds;
}

// Lines stored before the PDF line-merge fix kept the PDF's wrapped rows. Rule: line B joins line A (the line built so far)
// when A is text or a bullet, A does not end with . : ; ! ? (or such a mark then a closing bracket or quote), B is text
// (never a name, headline, contact, heading, role or bullet start), and either B starts with a lowercase letter, a digit,
// "(" or "&", or A is at least 60 characters and stops mid-phrase (a comma, a hyphen, or a word such as "and", "of", "with")
// and B is not a "Label: ..." line. A long line that ends on a full word (a bullet without a marker) is left alone, so a
// resume read by the current parser is unchanged. Joining again changes nothing.
const MID = /(?:[,/&+-]|\b(?:and|or|of|the|a|an|to|with|in|on|for|across|by|from|at|as|into|through|including|via))$/i;
export function repairLines(lines) {
  const kinds = classify(lines), out = [], outKinds = [];
  lines.forEach((l, i) => {
    const a = out[out.length - 1], ak = outKinds[outKinds.length - 1], b = String(l ?? "").trim();
    const joins = a != null && b && (ak === "text" || ak === "bullet") && kinds[i] === "text" && a.trim() && !ENDS_SENTENCE.test(a.trim())
      && (/^[a-z0-9(&]/.test(b) || (a.trim().length >= 60 && MID.test(a.trim()) && !/^[\p{L} &/]{1,30}:/u.test(b)));
    if (joins) out[out.length - 1] = `${a.trimEnd()} ${b}`;
    else { out.push(l); outKinds.push(kinds[i]); }
  });
  return out;
}

const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);

// A role line split so that role + sep + dates is the line exactly (the preview edits the text it shows).
export function roleParts(l) {
  const m = DATES_AT_END.exec(l);
  if (!m || !m[2] || m.index === 0) return { role: l, sep: "", dates: "" };
  return { role: l.slice(0, m.index), sep: m[1], dates: l.slice(m.index + m[1].length) };
}

// The inside of one line's element, as HTML. A bullet's marker is not shown (the list draws its own); see `pre`.
function inner(l, k) {
  if (k === "bullet") return esc(l.slice(bulletOf(l).length));
  if (k === "role") { const p = roleParts(l); return p.dates ? `<span class="r-what">${esc(p.role)}</span><span class="r-sep">${esc(p.sep)}</span><span class="r-dates">${esc(p.dates)}</span>` : `<span class="r-what">${esc(l)}</span>`; }
  return esc(l);
}

// The resume's markup: one element per line, each with data-i (its line index) and the class `ln r-<kind>`.
// Runs of bullets sit in one <ul class="r-list">. `attrs(i)` adds attributes and classes for line i
// ({ cls, attrs }); a bullet element carries data-pre, the marker its text had, so an edit can put it back.
export function resumeMarkup(lines, { name = true, attrs = () => ({}) } = {}) {
  const kinds = classify(lines, { name });
  let html = "", inList = false;
  lines.forEach((l, i) => {
    const k = kinds[i], a = attrs(i) || {}, li = k === "bullet";
    if (li && !inList) { html += `<ul class="r-list">`; inList = true; }
    if (!li && inList) { html += `</ul>`; inList = false; }
    const tag = li ? "li" : k === "heading" ? "h3" : "div";
    const pre = li ? ` data-pre="${esc(bulletOf(l))}"` : "";
    html += `<${tag} class="ln r-${k}${a.cls ? " " + a.cls : ""}" data-i="${i}"${pre}${a.attrs ? " " + a.attrs : ""}>${inner(String(l ?? ""), k)}</${tag}>`;
  });
  return html + (inList ? "</ul>" : "");
}

// The CSS for the downloads (PDF print and Word), the same layout as .resume-paper in styles.css.
export const RESUME_DOC_CSS = `body{font:400 10.5pt/1.35 Arial,Helvetica,sans-serif;color:#191919;margin:0.6in}
.r-name{font-size:20pt;font-weight:700;text-align:center;color:#3a2fa0;margin:0}
.r-headline{font-weight:700;text-align:center;text-transform:uppercase;letter-spacing:.5px;margin:2pt 0 0}
.r-contact{font-size:9pt;text-align:center;margin:2pt 0 0}
.r-heading{font-size:10.5pt;font-weight:700;font-variant:small-caps;letter-spacing:.6px;color:#3a2fa0;border-bottom:.75pt solid #3a2fa0;margin:10pt 0 4pt;padding-bottom:1pt}
.r-what{font-weight:700}.r-sep{display:none}.r-dates{font-style:italic;float:right}
.r-role-line{margin:6pt 0 1pt}
.r-list{margin:2pt 0 4pt;padding-left:14pt}.r-list li{margin:1pt 0;padding-left:2pt}
.r-text{margin:2pt 0}
@media print{body{margin:0}@page{margin:0.6in}}`;

// The downloads' body: the same structure as the preview, without the editing attributes.
export function resumeDocHtml(lines, { name = "", named = true } = {}) {
  const head = name ? `<h1 class="r-name">${esc(name)}</h1>` : "";
  const kinds = classify(lines, { name: named });
  let html = "", inList = false;
  lines.forEach((l, i) => {
    const k = kinds[i], li = k === "bullet";
    if (li && !inList) { html += `<ul class="r-list">`; inList = true; }
    if (!li && inList) { html += `</ul>`; inList = false; }
    if (li) html += `<li>${inner(l, k)}</li>`;
    else if (k === "name") html += `<h1 class="r-name">${esc(l)}</h1>`;
    else if (k === "heading") html += `<h2 class="r-heading">${esc(l)}</h2>`;
    else if (k === "role") { const p = roleParts(l); html += `<p class="r-role-line"><b class="r-what">${esc(p.role)}</b>${p.dates ? ` <i class="r-dates">${esc(p.dates)}</i>` : ""}</p>`; }
    else html += `<p class="r-${k}">${esc(l)}</p>`;
  });
  return head + html + (inList ? "</ul>" : "");
}
