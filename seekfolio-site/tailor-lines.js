// Rule-based tailoring of an uploaded resume's own lines. No AI model, no network. Nothing here adds, deletes or rewords a
// line; it only finds the skills line and proposes swapping two lines of one section. `mentions(text)` returns the
// skills a text names (live.js skillsIn), so this file needs no page.

const HEAD_WORDS = /^(?:professional |career |executive )?(?:summary|profile|objective|experience|work experience|professional experience|employment(?: history)?|work history|education|skills|core skills|key skills|technical skills|top skills|tools|tools (?:&|and) technologies|core competencies|competencies|projects|certifications?|awards|publications|languages|interests|volunteer(?:ing)?(?: experience)?|references)\s*:?$/i;
const SKILLS_HEAD = /^(?:(?:core|key|technical|top|professional) )?(?:skills|tools|competencies|core competencies|tools (?:&|and) technologies)(?: (?:&|and) tools)?\s*:?$/i;
const LABELLED = /^((?:[\w&/+-]+ ){0,3}(?:skills?|tools?|technologies|competencies|software|methods|expertise)\s*:\s*)(.*)$/i;
const DATE_RANGE = /\b(?:19|20)\d{2}\s*(?:-|–|—|to)\s*(?:(?:19|20)\d{2}|present|current|now)\b|\b(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+(?:19|20)\d{2}\b/i;
const DELIM = /\s*([,;|•·])\s*/g;

const trim = (l) => String(l ?? "").trim();
export function isHeading(line) {
  const t = trim(line);
  if (!t || t.length > 40) return false;
  if (HEAD_WORDS.test(t)) return true;
  const w = t.split(/\s+/).length;
  return w <= 5 && /[A-Z]/.test(t) && t === t.toUpperCase() && !/\d/.test(t) && !/[.!?]$/.test(t);
}

// Splits "A | B | C" on the delimiter the line uses most, and remembers the exact separator (" | ", ", ", "·") to put back.
function splitList(text) {
  const found = [...text.matchAll(DELIM)];
  if (!found.length) return null;
  const count = {};
  for (const m of found) count[m[0]] = (count[m[0]] || 0) + 1;
  const kind = {};
  for (const m of found) kind[m[1]] = (kind[m[1]] || 0) + 1;
  const ch = Object.keys(kind).sort((a, b) => kind[b] - kind[a])[0];
  const sep = Object.keys(count).filter((s) => s.includes(ch)).sort((a, b) => count[b] - count[a])[0];
  const items = text.split(new RegExp(`\\s*${ch.replace(/[|]/g, "\\|")}\\s*`)).map((s) => s.trim()).filter(Boolean);
  return items.length >= 2 ? { sep, items } : null;
}
const shortItems = (items) => items.every((s) => s.length <= 40 && s.split(/\s+/).length <= 5);

// The skills line: a "Skills", "Core skills", "Technical skills" or "Tools" heading followed by lines (the one with the most
// skills is used), a labelled line ("Skills: A · B"), or any line that lists three or more known skills.
export function findSkillsLine(lines, mentions) {
  const known = (items) => items.filter((s) => mentions(s).length).length;
  const fromList = (at, head, text, min) => {
    const list = splitList(text);
    return list && shortItems(list.items) && list.items.length >= min ? { at, head, sep: list.sep, items: list.items } : null;
  };
  for (let i = 0; i < lines.length; i++) {
    const t = trim(lines[i]);
    if (SKILLS_HEAD.test(t)) {
      let best = null;
      for (let k = i + 1; k < lines.length && !isHeading(lines[k]); k++) {
        const found = fromList(k, "", lines[k], 2);
        if (found && (!best || known(found.items) > known(best.items))) best = found;
      }
      if (best) return best;
    }
  }
  for (let i = 0; i < lines.length; i++) {
    const m = lines[i].match(LABELLED);
    const found = m && !isHeading(lines[i]) && fromList(i, m[1], m[2], 2);
    if (found) return found;
  }
  for (let i = 0; i < lines.length; i++) {
    const found = !isHeading(lines[i]) && !DATE_RANGE.test(lines[i]) && fromList(i, "", lines[i], 3);
    if (found && known(found.items) >= 3) return found;
  }
  return null;
}

// "Move up" suggestions. A block is the run of lines between a heading (or a dated job line) and the next one. In each block the
// lines that name the most of the posting's skills should come first. Each suggestion swaps two lines' text (a line cannot be
// moved by replacing one line), and no line is in more than one suggestion, so each can be accepted or skipped on its own.
export function moveUps(lines, named, mentions, skip = -1) {
  return moveUpsBy(lines, (l) => mentions(l).filter((s) => named.includes(s)).length, skip);
}
// The same swaps for any worth of a line, such as the summed scores of the posting's keywords it has (tailor-keywords.js).
export function moveUpsBy(lines, score, skip = -1) {
  const blocks = []; let cur = null;
  lines.forEach((l, i) => {
    if (isHeading(l) || DATE_RANGE.test(l)) { cur = []; blocks.push(cur); }
    else if (cur && trim(l) && i !== skip) cur.push(i);
  });
  const used = new Set(), swaps = [];
  for (const b of blocks) {
    for (let p = 0; p < b.length; p++) {
      if (used.has(b[p])) continue;
      let q = -1;
      for (let k = p + 1; k < b.length; k++) if (!used.has(b[k]) && score(lines[b[k]]) > (q < 0 ? score(lines[b[p]]) : score(lines[b[q]]))) q = k;
      if (q < 0) continue;
      swaps.push({ line: b[p], with: b[q] }); used.add(b[p]); used.add(b[q]);
    }
  }
  return swaps;
}

// What the Tailor page says when it has no change to suggest: what was checked, and what is left for the user to confirm.
// `k` is the page's kit: the skills the posting names, the ones to confirm, and whether a skills line was found.
export function emptyNote(k) {
  if (!k.live) return "There’s nothing in your resume to reword for this posting. SeekFolio won’t add experience you don’t have.";
  const no = "SeekFolio won’t add experience you don’t have.";
  if (!k.named.length) return `This posting names none of the skills SeekFolio checks for, so there was nothing to match your resume against. ${no}`;
  const m = k.named.length, n = k.shown, left = m - n, one = left === 1;
  const checked = `Your resume already shows ${n} of ${m} skill${m === 1 ? "" : "s"} this posting names, and they are already in the best order.`;
  if (!left) return `${checked} ${no}`;
  const noLine = k.skillsLine ? "" : " Your resume has no skills line SeekFolio can recognise, so a skill you confirm cannot be added to it.";
  return `${checked} ${left} ${one ? "is" : "are"} not in your resume: confirm ${one ? "it" : "them"} below if you have ${one ? "it" : "them"}.${noLine} ${no}`;
}
