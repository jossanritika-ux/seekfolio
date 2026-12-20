// LinkedIn Connections.csv, read in the browser only. Nothing is uploaded.
// Kept: name, position, company and profile link. Email addresses are not kept.

function parseCsv(text) {
  const rows = []; let row = [], cell = "", quoted = false;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (quoted) { if (c === '"') { if (text[i + 1] === '"') { cell += '"'; i++; } else quoted = false; } else cell += c; }
    else if (c === '"') quoted = true;
    else if (c === ",") { row.push(cell); cell = ""; }
    else if (c === "\n" || c === "\r") { if (c === "\r" && text[i + 1] === "\n") i++; row.push(cell); rows.push(row); row = []; cell = ""; }
    else cell += c;
  }
  if (cell || row.length) { row.push(cell); rows.push(row); }
  return rows;
}

// LinkedIn puts a few note lines above the header, so find the header first.
export function parseConnections(text) {
  const rows = parseCsv(String(text).replace(/^﻿/, ""));
  const head = rows.findIndex((r) => r.includes("First Name") && r.includes("Company"));
  if (head < 0) return null;
  const col = (name) => rows[head].indexOf(name);
  const at = [col("First Name"), col("Last Name"), col("Position"), col("Company"), col("URL")];
  return rows.slice(head + 1).map((r) => {
    const [first, last, t, c, u] = at.map((i) => (i < 0 ? "" : (r[i] || "").trim()));
    return { n: `${first} ${last}`.trim(), t, c, u: /^https:\/\//i.test(u) ? u : "" };
  }).filter((p) => p.n);
}

// "Salesforce, Inc." and "salesforce" are the same company; "Salesforce Ventures" is not.
const key = (s) => String(s).toLowerCase().replace(/[.,]/g, " ").replace(/\b(inc|llc|ltd|corp|corporation)\b/g, " ").replace(/\s+/g, " ").trim();
const ALIAS = { expedia: ["expedia group"] };

export function knownAt(conn, company) {
  if (!conn) return [];
  const k = key(company), names = [k, ...(ALIAS[k] || [])];
  return conn.list.map((p, i) => ({ ...p, i })).filter((p) => names.includes(key(p.c)));
}
