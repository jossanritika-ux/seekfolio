// LinkedIn search links. Built in the browser from the company and the user's own resume lines, and opened in the
// user's own LinkedIn account. SeekFolio reads nothing from LinkedIn and uploads nothing.

const BASE = "https://www.linkedin.com/search/results/people/?keywords=";
const SECOND = "&network=%5B%22S%22%5D"; // LinkedIn's "2nd connections" filter

const url = (words, second = false) => BASE + encodeURIComponent(words.replace(/\s+/g, " ").trim()) + (second ? SECOND : "");

const SCHOOL = /\b(university|college|institute|school of)\b/i;
const DATE = /\b(?:(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+)?(?:19|20)\d{2}\s*(?:-|–|—|to)\s*(?:(?:(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+)?(?:19|20)\d{2}|present|current|now)\b/i;
const TITLE = /\b(designer|engineer|developer|manager|director|researcher|lead|analyst|scientist|architect|consultant|strategist|specialist|founder|producer|writer|head of|vp|intern|product|ux|ui|senior|junior|staff|principal|freelance|contract)\b/i;
const PLACE = /^[A-Z][A-Za-z.'’ -]+,\s*(?:[A-Z]{2}|[A-Z][A-Za-z.'’ -]+)$|^remote$/i;
const NAME = /^(?:(?:[A-Z0-9&][\w&.'’-]*|of|and|the|for|de|la)\s?)+$/; // a company name is capitalised, not a phrase
const SEP = /\s*(?:\||·|•|–|—|\s-\s|;)\s*/;
const DEGREE_LEAD = /^(?:(?:b\.?\s?[as]\.?|m\.?\s?[as]\.?|b\.?f\.?a\.?|m\.?f\.?a\.?|mba|ph\.?d\.?|bachelor|master|associate|diploma)\b[^,]*?\b(?:from|at)\s+)/i;
const words = (s) => s.split(/\s+/).filter(Boolean).length;

// The schools named in a resume: each line that has University, College, Institute or School of, cut down to the
// school's own name. De-duplicated, at most 3.
export function schoolsOf(lines) {
  const out = [];
  for (const line of lines || []) {
    if (typeof line !== "string" || line.length > 120 || !SCHOOL.test(line)) continue;
    for (let seg of line.split(SEP).flatMap((s) => s.split(/,\s*/))) {
      seg = seg.replace(DEGREE_LEAD, "").replace(/\(.*?\)/g, "").replace(/\b(?:19|20)\d{2}\b.*$/, "").trim();
      if (!SCHOOL.test(seg) || words(seg) > 7 || !/^[A-Z]/.test(seg) || /[.:!?]$/.test(seg)) continue;
      if (!out.some((s) => s.toLowerCase() === seg.toLowerCase())) out.push(seg);
      break;
    }
  }
  return out.slice(0, 3);
}

// Past employers, only from lines with a date range (such as "Acme Corp | Senior Designer | 2019 - 2022"). After the
// dates, job titles and places are taken out, exactly one name must remain, or the line is skipped. Never guessed.
export function employersOf(lines) {
  const out = [];
  for (const line of lines || []) {
    if (typeof line !== "string" || line.length > 120 || !DATE.test(line) || SCHOOL.test(line)) continue;
    const rest = line.replace(DATE, "|").split(SEP).map((s) => s.replace(/^[^\w(]+|[^\w).]+$/g, "").trim()).filter((s) => s && !TITLE.test(s) && !PLACE.test(s) && !/\d/.test(s));
    const at = rest.length === 1 ? rest[0] : null;
    if (at && words(at) <= 4 && NAME.test(at) && !out.some((s) => s.toLowerCase() === at.toLowerCase())) out.push(at);
  }
  return out.slice(0, 3);
}

// [label, link] pairs for one company. `schools` and `employers` come from the signed-in account's resume (or the demo's).
export function searchLinks(company, { schools = [], employers = [] } = {}) {
  const co = String(company || "").trim();
  return [
    [`People at ${co}`, url(co)],
    [`Your 2nd connections at ${co}`, url(co, true)],
    ...schools.map((s) => [`${s} alumni at ${co}`, url(`${s} ${co}`)]),
    ...employers.filter((e) => e.toLowerCase() !== co.toLowerCase()).map((e) => [`${e} alumni at ${co}`, url(`${e} ${co}`)]),
  ];
}
