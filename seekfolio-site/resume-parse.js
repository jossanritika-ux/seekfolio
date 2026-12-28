// Reads a resume (.pdf or .docx) in the browser only. Nothing is uploaded. Only the text lines are kept.

export const MAX_BYTES = 5 * 1024 * 1024;
export const ERRORS = {
  type: "That file type isn’t supported. Save as .docx or PDF and try again.",
  size: "That file is over 5 MB. Choose a smaller PDF or .docx.",
  unreadable: "Couldn’t open that file. It may be damaged or password-protected. Type your details instead.",
  noText: "Couldn’t read text from this file. Type your details instead.",
};
const fail = (k) => Object.assign(new Error(ERRORS[k]), { code: k });
const MAX_XML = 20e6;

const clean = (s) => s.replace(/\s+/g, " ").trim();
const tidy = (lines) => lines.map(clean).filter(Boolean);
const BULLET = /^(?:[•◦▪▫●○■□‣⁃∙·–—-]|\d{1,2}[.)])\s/;
const ENDS_SENTENCE = /[.:;!?]["'”’)]*$/;

/* ---------- DOCX ---------- */
const ENTITIES = { lt: "<", gt: ">", amp: "&", quot: '"', apos: "'" };
const decode = (s) => s.replace(/&(?:#x([0-9a-f]+)|#(\d+)|(lt|gt|amp|quot|apos));/gi, (m, hex, dec, name) => {
  if (name) return ENTITIES[name.toLowerCase()];
  const cp = hex ? parseInt(hex, 16) : +dec;
  return cp > 0 && cp <= 0x10ffff ? String.fromCodePoint(cp) : "";
});

// A paragraph is one line; a list paragraph (one with <w:numPr>, a Word bullet or number) starts with "• ". A soft break
// (<w:br/>) inside a paragraph only splits it when the text looks like a list or a short label; a long run of prose that was wrapped by hand stays together.
export function docxXmlLines(xml) {
  const lines = []; let segs = [], cur = "", list = false;
  const soft = () => { segs.push(cur); cur = ""; };
  const flush = () => {
    soft(); const at = lines.length;
    let out = "";
    segs.forEach((seg, i) => {
      if (i && !softJoin(out, seg)) { lines.push(out); out = ""; }
      out += (out ? " " : "") + seg;
    });
    lines.push(out); segs = [];
    if (list && clean(lines[at]) && !BULLET.test(clean(lines[at]))) lines[at] = "• " + lines[at];
  };
  for (const m of String(xml).matchAll(/<w:p[\s>]|<\/w:p>|<w:numPr\b|<w:tab\s*\/>|<w:(?:br|cr)\b[^>]*\/>|<w:t(?:\s[^>]*)?>([^<]*)<\/w:t>/g)) {
    const t = m[0];
    if (m[1] !== undefined) cur += decode(m[1]);
    else if (t.startsWith("<w:tab")) cur += " ";
    else if (t.startsWith("<w:br") || t.startsWith("<w:cr")) soft();
    else if (t.startsWith("<w:numPr")) list = true;
    else if (t.startsWith("<w:p") || t === "</w:p>") { if (cur || segs.length) flush(); cur = ""; segs = []; list = false; }
  }
  if (cur || segs.length) flush();
  return tidy(lines);
}
const softJoin = (prev, next) => { const a = clean(prev), b = clean(next); return a.length >= 50 && !ENDS_SENTENCE.test(a) && !BULLET.test(b) && !BULLET.test(a); };

async function inflateRaw(bytes) {
  const out = []; let total = 0;
  const reader = new Blob([bytes]).stream().pipeThrough(new DecompressionStream("deflate-raw")).getReader();
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.length;
    if (total > MAX_XML) { reader.cancel(); throw fail("unreadable"); }
    out.push(value);
  }
  return new Blob(out).arrayBuffer().then((b) => new Uint8Array(b));
}

// Finds one entry through the zip's central directory. Handles stored (0) and deflated (8) entries.
export async function zipEntry(bytes, wanted) {
  const v = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  let end = -1;
  for (let i = bytes.length - 22; i >= Math.max(0, bytes.length - 22 - 65535); i--) if (v.getUint32(i, true) === 0x06054b50) { end = i; break; }
  if (end < 0) throw fail("unreadable");
  let p = v.getUint32(end + 16, true);
  for (let n = v.getUint16(end + 10, true); n > 0 && p + 46 <= bytes.length && v.getUint32(p, true) === 0x02014b50; n--) {
    const method = v.getUint16(p + 10, true), size = v.getUint32(p + 20, true), nameLen = v.getUint16(p + 28, true), extra = v.getUint16(p + 30, true), note = v.getUint16(p + 32, true), local = v.getUint32(p + 42, true);
    const name = new TextDecoder().decode(bytes.subarray(p + 46, p + 46 + nameLen));
    if (name === wanted) {
      if (local + 30 > bytes.length || v.getUint32(local, true) !== 0x04034b50) throw fail("unreadable");
      const start = local + 30 + v.getUint16(local + 26, true) + v.getUint16(local + 28, true);
      const data = bytes.subarray(start, start + size);
      if (data.length !== size) throw fail("unreadable");
      if (method === 0) return data;
      if (method === 8) return inflateRaw(data);
      throw fail("unreadable");
    }
    p += 46 + nameLen + extra + note;
  }
  return null;
}

async function docxLines(bytes) {
  const xml = await zipEntry(bytes, "word/document.xml");
  if (!xml) throw fail("unreadable");
  return docxXmlLines(new TextDecoder().decode(xml));
}

/* ---------- PDF ---------- */
// Text items carry their position in transform[4] (x) and transform[5] (y). Items on the same baseline make one row.
// A row is then joined to the one above it when the two are a wrapped paragraph (see wraps), so one paragraph is one line.
const DATE = /\b(?:19|20)\d\d\b|\b(?:present|current|now)\b/i;
const titleCase = (t) => t.split(" ").every((w) => /^[A-Z0-9&]/.test(w) || /^(?:and|of|the|for|&)$/.test(w));
const looksHeading = (t) => (/[A-Z]/.test(t) && t === t.toUpperCase()) || (t.length <= 30 && !ENDS_SENTENCE.test(t) && !/,/.test(t) && t.split(" ").length <= 4 && titleCase(t));
const looksStandalone = (t) => /\||@|https?:|www\./.test(t) || DATE.test(t.slice(-30));

// Rule: row `r` continues row `p` only if all hold:
//  (a) the gap between baselines is at most 1.6 line heights (a paragraph gap is larger) and the font height is about equal;
//  (b) p does not end with . : ; ! ?, is not a heading (ALL CAPS, or short with no punctuation), and is not a contact or dated line;
//  (c) p ran to the right margin: its right edge is >= 85% of the widest row's right edge on the page;
//  (d) r does not start with a bullet marker, is not an ALL CAPS or short Title Case heading, and is not a contact or dated line.
function wraps(p, r, margin) {
  const gap = p.y - r.y, h = Math.max(p.h, r.h);
  return gap > 0 && gap <= h * 1.6 && Math.abs(p.h - r.h) <= h * 0.15
    && !ENDS_SENTENCE.test(p.text) && !looksHeading(p.text) && !looksStandalone(p.text)
    && p.right >= margin * 0.85
    && !BULLET.test(r.text) && !looksHeading(r.text) && !looksStandalone(r.text);
}

// Bullet glyphs: the Unicode ones, and the private-use code points a Symbol or Wingdings font gives (U+F0B7, U+F0A7 ...).
const GLYPHS = /[\u2022\u2023\u2043\u25AA\u25AB\u25A0\u25CF\uF0B7\uF0A7\uF0A8\uF076\uF0D8\uF0FC\uF06E]/g;
const LONE_BULLET = /^•$/;

export function pdfItemLines(items) {
  const rows = [];
  for (const raw of items) {
    if (typeof raw?.str !== "string" || !raw.transform) continue;
    const it = { ...raw, str: raw.str.replace(GLYPHS, "•") };
    if (!it.str.trim()) continue;
    const x = it.transform[4], y = it.transform[5], h = it.height || Math.abs(it.transform[3]) || 10;
    const row = rows.find((r) => Math.abs(r.y - y) <= Math.max(2, h * 0.4));
    if (row) row.items.push({ x, w: it.width || 0, h, s: it.str }); else rows.push({ y, items: [{ x, w: it.width || 0, h, s: it.str }] });
  }
  const built = rows.sort((a, b) => b.y - a.y).map((r) => {
    let text = "", end = null;
    for (const i of r.items.sort((a, b) => a.x - b.x)) {
      if (end !== null && i.x - end > i.h * 0.15 && !/\s$/.test(text) && !/^\s/.test(i.s)) text += " ";
      text += i.s; end = i.x + i.w;
    }
    return { y: r.y, text: clean(text), h: Math.max(...r.items.map((i) => i.h)), right: Math.max(...r.items.map((i) => i.x + i.w)) };
  }).filter((r) => r.text).map((r) => ({ ...r, text: r.text.replace(/^•\s*/, "• ") }));
  // A bullet glyph drawn a little above or below its text makes a row of its own: it goes in front of the nearest row.
  for (const b of built.filter((r) => LONE_BULLET.test(r.text.trim()))) {
    const near = built.filter((r) => r !== b && !LONE_BULLET.test(r.text.trim()) && Math.abs(r.y - b.y) <= Math.max(r.h, b.h) * 1.2)
      .sort((p, q) => Math.abs(p.y - b.y) - Math.abs(q.y - b.y))[0];
    if (near) { near.text = near.text.startsWith("• ") ? near.text : "• " + near.text; b.text = ""; }
  }
  for (let i = built.length - 1; i >= 0; i--) if (!built[i].text) built.splice(i, 1);
  const margin = Math.max(0, ...built.map((r) => r.right));
  const lines = [];
  let prev = null;
  for (const r of built) {
    if (prev && wraps(prev, r, margin)) { lines[lines.length - 1] += " " + r.text; prev = { ...r, text: lines[lines.length - 1], y: r.y, h: r.h, right: r.right }; }
    else { lines.push(r.text); prev = r; }
  }
  return tidy(lines);
}

async function pdfLines(bytes) {
  const pdfjs = await import("./vendor/pdfjs/pdf.min.mjs");
  pdfjs.GlobalWorkerOptions.workerSrc = new URL("./vendor/pdfjs/pdf.worker.min.mjs", import.meta.url).href;
  const task = pdfjs.getDocument({ data: bytes, isEvalSupported: false }), doc = await task.promise;
  const lines = [];
  try {
    for (let n = 1; n <= Math.min(doc.numPages, 10); n++) lines.push(...pdfItemLines((await (await doc.getPage(n)).getTextContent()).items));
  } finally { task.destroy(); }
  return lines;
}

/* ---------- entry point ---------- */
// Accepts anything with name, size and arrayBuffer() (a File, or a stand-in in tests).
export async function extractText(file) {
  const ext = /\.(pdf|docx)$/i.exec(file?.name || "")?.[1].toLowerCase();
  if (!ext) throw fail("type");
  if (file.size > MAX_BYTES) throw fail("size");
  const bytes = new Uint8Array(await file.arrayBuffer());
  if (bytes.length > MAX_BYTES) throw fail("size");
  const isPdf = new TextDecoder("latin1").decode(bytes.subarray(0, 1024)).includes("%PDF-");
  const isZip = bytes[0] === 0x50 && bytes[1] === 0x4b && bytes[2] === 3 && bytes[3] === 4;
  if (ext === "pdf" ? !isPdf : !isZip) throw fail("unreadable");
  let lines;
  try { lines = ext === "pdf" ? await pdfLines(bytes) : await docxLines(bytes); } catch (e) { throw e.code ? e : fail("unreadable"); }
  if (lines.join("").length < 20) throw fail("noText");
  return { lines };
}

/* ---------- guessing the profile ---------- */
const TITLE_WORDS = /\b(designer|engineer|developer|manager|director|researcher|lead|analyst|scientist|architect|consultant|strategist|specialist|founder|producer|writer|head of|vp|intern|product|ux|ui)\b/i;
const TLD = "com|org|net|io|dev|design|co|me|app|ai|site|page|pages|work|studio|tech|info|online|xyz|us|uk|ca|in";
const esc = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");

export function guessProfile(lines, knownSkills = []) {
  const top = lines.slice(0, 12), text = lines.join("\n");
  const out = { name: "", title: "", loc: "", years: "", site: "", email: "", skills: [] };
  out.email = text.match(/[A-Z0-9._%+-]+@[A-Z0-9-]+(?:\.[A-Z0-9-]+)*\.[A-Z]{2,}/i)?.[0] || "";
  const noMail = text.replace(/[^\s]*@[^\s]*/g, " ");
  const urlRe = new RegExp(`(?<![\\w@.-])(?:https?:\\/\\/)?(?:[a-z0-9-]+\\.)+(?:${TLD})(?![\\w-])(?:\\/[^\\s,;|)]*)?`, "gi");
  const url = (noMail.match(urlRe) || []).find((u) => !/linkedin\./i.test(u));
  out.site = url ? url.replace(/^https?:\/\//i, "").replace(/[.\/]+$/, "") : "";

  const segs = (l) => l.replace(/\S*[\d@]\S*/g, "|").split(/\s*[|·•–—;]\s*|\s{2,}/).map(clean).filter(Boolean);
  const nameAt = top.findIndex((l) => /^[A-Za-zÀ-ÿ][A-Za-zÀ-ÿ.'’-]*(?: [A-Za-zÀ-ÿ][A-Za-zÀ-ÿ.'’-]*){1,3}$/.test(l) && !TITLE_WORDS.test(l) && !/^(resume|curriculum vitae|cv|summary|profile|experience|education|skills)\b/i.test(l));
  if (nameAt >= 0) out.name = top[nameAt];
  const titleLine = (l) => segs(l).find((s) => TITLE_WORDS.test(s) && s.length <= 60 && !/[@\d]/.test(s) && !urlRe.test(s));
  const after = nameAt >= 0 ? top.slice(nameAt + 1, nameAt + 3) : [];
  out.title = after.map(titleLine).find(Boolean) || top.map(titleLine).find(Boolean) || "";
  const place = /^[A-Z][A-Za-z.'’ -]+,\s*(?:[A-Z]{2}|[A-Z][A-Za-z.'’ -]+)$/;
  out.loc = top.flatMap(segs).find((s) => s.length <= 40 && place.test(s) && !TITLE_WORDS.test(s)) || "";

  const yr = text.match(/\b(\d{1,2})(\+?)\s*years?(?:['’]s?)?(?: of)?(?: [\w-]+){0,3} experience\b|\bexperience[^.\n]{0,20}?\b(\d{1,2})(\+?)\s*years?\b/i);
  if (yr) out.years = `${yr[1] || yr[3]}${yr[2] || yr[4] || ""} years`;

  out.skills = [...new Set(knownSkills)].filter((s) => new RegExp(`(?<![\\w])${esc(s)}(?![\\w])`, "i").test(text));
  return out;
}
