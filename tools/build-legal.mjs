// Builds the public legal pages in seekfolio-site/ from docs/legal/*.md. No dependencies.
//   node tools/build-legal.mjs                  write the five pages
//   node tools/build-legal.mjs --publish-check  exit 1 while any [PLACEHOLDER] or DRAFT remains
// The converter handles only what those documents use: headings, paragraphs, lists, tables,
// blockquotes, rules, bold, italic, inline code and links. All text is escaped.
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { footerHtml } from "../seekfolio-site/site-footer.js";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");

// source document -> page file. A link to any other .md document is shown as plain text.
export const PAGES = {
  "privacy-policy.md": "privacy.html",
  "terms-of-service.md": "terms.html",
  "cookie-and-storage-notice.md": "cookies.html",
  "job-content-and-takedown-policy.md": "takedown.html",
  "subprocessors.md": "subprocessors.html",
};

export const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

const PLACEHOLDER = /\[[A-Z][A-Z0-9 /,:.-]*\]/g;
const mark = (html) => html.replace(PLACEHOLDER, (m) => `<mark>${m}</mark>`);

function href(url) {
  const [path, hash] = url.split("#");
  if (/^(https?:|mailto:)/i.test(url)) return url;
  if (url.startsWith("#")) return url;
  if (PAGES[path]) return `/${PAGES[path]}${hash ? `#${hash}` : ""}`;
  return null; // unpublished document or anything else: no link
}

export function inline(text) {
  return text.split(/(`[^`]+`)/).map((part) => {
    if (part.length > 1 && part.startsWith("`") && part.endsWith("`")) {
      const code = esc(part.slice(1, -1));
      return /\[.*\]/.test(code) ? `<code><mark>${code}</mark></code>` : `<code>${code}</code>`;
    }
    let h = esc(part);
    h = h.replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (_, label, url) => {
      const target = href(url.replace(/&amp;/g, "&"));
      return target ? `<a href="${esc(target)}">${label}</a>` : label;
    });
    h = h.replace(/\*\*(.+?)\*\*/g, "<strong>$1</strong>").replace(/\*([^*\s][^*]*?)\*/g, "<em>$1</em>");
    return mark(h);
  }).join("");
}

const slug = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
const cells = (line) => line.trim().replace(/^\|/, "").replace(/\|$/, "").split("|").map((c) => c.trim());
const isRule = (l) => /^\s*(-{3,}|\*{3,})\s*$/.test(l);
const isTableSep = (l) => /^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)*\|?\s*$/.test(l) && l.includes("|");
const LIST = /^(\s*)([-*]|\d+\.)\s+(.*)$/;

export function convert(md) {
  const lines = md.replace(/\r\n?/g, "\n").split("\n");
  const out = [];
  let i = 0;
  while (i < lines.length) {
    const line = lines[i];
    if (!line.trim()) { i++; continue; }
    let m;
    if ((m = line.match(/^(#{1,6})\s+(.*?)\s*#*\s*$/))) {
      const n = m[1].length;
      out.push(`<h${n} id="${esc(slug(m[2]))}">${inline(m[2])}</h${n}>`);
      i++;
    } else if (isRule(line)) {
      out.push("<hr>"); i++;
    } else if (line.startsWith(">")) {
      const block = [];
      while (i < lines.length && lines[i].startsWith(">")) block.push(lines[i++].replace(/^>\s?/, ""));
      out.push(`<blockquote>${convert(block.join("\n"))}</blockquote>`);
    } else if (line.includes("|") && i + 1 < lines.length && isTableSep(lines[i + 1])) {
      const head = cells(line);
      i += 2;
      const rows = [];
      while (i < lines.length && lines[i].trim() && lines[i].includes("|")) rows.push(cells(lines[i++]));
      out.push(`<div class="table-wrap"><table><thead><tr>${head.map((c) => `<th scope="col">${inline(c)}</th>`).join("")}</tr></thead><tbody>${rows.map((r) => `<tr>${r.map((c) => `<td>${inline(c)}</td>`).join("")}</tr>`).join("")}</tbody></table></div>`);
    } else if ((m = line.match(LIST))) {
      const tag = /\d/.test(m[2]) ? "ol" : "ul";
      const items = [];
      while (i < lines.length && lines[i].trim()) {
        const lm = lines[i].match(LIST);
        if (lm) items.push(lm[3]);
        else if (items.length && /^\s+\S/.test(lines[i])) items[items.length - 1] += ` ${lines[i].trim()}`;
        else break;
        i++;
      }
      out.push(`<${tag}>${items.map((t) => `<li>${inline(t)}</li>`).join("")}</${tag}>`);
    } else {
      const para = [];
      while (i < lines.length && lines[i].trim() && !/^(#{1,6}\s|>)/.test(lines[i]) && !isRule(lines[i]) && !LIST.test(lines[i])) para.push(lines[i++].trim());
      out.push(`<p>${inline(para.join(" "))}</p>`);
    }
  }
  return out.join("\n");
}

// Same CSP as index.html, read from it so the pages can never loosen it.
const cspOf = (html) => html.match(/<meta http-equiv="Content-Security-Policy" content="([^"]*)"/)[1];

export function page(md, csp) {
  const title = (md.match(/^#\s+(.*)$/m) || [, "SeekFolio"])[1];
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta http-equiv="Content-Security-Policy" content="${csp}">
  <meta name="referrer" content="no-referrer">
  <meta name="robots" content="index">
  <title>${esc(title)}</title>
  <link rel="icon" type="image/svg+xml" href="/assets/logo-mark.svg">
  <link rel="preconnect" href="https://fonts.googleapis.com">
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
  <link href="https://fonts.googleapis.com/css2?family=Instrument+Serif&family=JetBrains+Mono&family=Manrope:wght@400..800&display=swap" rel="stylesheet">
  <link rel="stylesheet" href="tokens.css">
  <link rel="stylesheet" href="styles.css">
  <link rel="stylesheet" href="legal.css">
</head>
<body>
  <header class="header">
    <a class="logo" href="/"><img src="assets/logo-mark.svg" alt=""><span>Seek<b>Folio</b></span></a>
  </header>
  <main class="legal">
    <a class="legal-back t-body-14" href="/">&larr; Back</a>
    <article>
${convert(md)}
    </article>
  </main>
  ${footerHtml()}
</body>
</html>
`;
}

export function buildAll(root = ROOT) {
  const csp = cspOf(readFileSync(join(root, "seekfolio-site/index.html"), "utf8"));
  const result = {};
  for (const [src, dest] of Object.entries(PAGES)) result[dest] = page(readFileSync(join(root, "docs/legal", src), "utf8"), csp);
  return result;
}

// Pre-launch gate: the drafts must be final. Looks at the generated text, so it also sees the footer.
export function publishProblems(pages) {
  const problems = [];
  for (const [file, html] of Object.entries(pages)) {
    if (/<mark>/.test(html) || /mailto:\[/.test(html)) problems.push(`${file}: unfilled [PLACEHOLDER]`);
    if (/DRAFT/.test(html)) problems.push(`${file}: still marked DRAFT`);
  }
  return problems;
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const pages = buildAll();
  if (process.argv.includes("--publish-check")) {
    const problems = publishProblems(pages);
    if (problems.length) { console.error(`Not ready to publish:\n  ${problems.join("\n  ")}`); process.exit(1); }
    console.log("legal pages are publishable");
  } else {
    for (const [file, html] of Object.entries(pages)) writeFileSync(join(ROOT, "seekfolio-site", file), html);
    console.log(`wrote ${Object.keys(pages).join(", ")}`);
  }
}
