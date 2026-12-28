// Keywords of a live posting (GET /api/jobs/{id}/keywords, worked out on the server from the public posting only) matched
// against an uploaded resume's own lines, here in the browser. The resume never leaves the page: the one request is a GET
// with the job's id in the path and no body. While the keywords load, or if they cannot be had, the Tailor page keeps its
// skill-pattern behaviour.

// The normal form of PostingKeywords.words on the server: lower case, apostrophes dropped, everything but a-z 0-9 + # a
// space (so a hyphen and a space are equal), a simple plural taken off each word.
export function stem(w) {
  if (w.length <= 3 || !w.endsWith("s")) return w;
  if (w.endsWith("ies")) return w.slice(0, -3) + "y";
  if (/(?:sses|xes|ches|shes)$/.test(w)) return w.slice(0, -2);
  if (/(?:ss|us|is|ics)$/.test(w)) return w;
  return w.slice(0, -1);
}
export const words = (text) => String(text ?? "").toLowerCase().replace(/['’]/g, "").replace(/[^a-z0-9+#]+/g, " ").trim().split(" ").filter(Boolean).map(stem);

// A one-word keyword is in a line when the word is; a two- or three-word one when all its words are in that same line.
export function inLine(phrase, line) {
  const p = words(phrase), l = new Set(words(line));
  return p.length > 0 && p.every((w) => l.has(w));
}

// A name that begins with a symbol (".NET") is matched on the line as written, symbol and all: words() makes a "." a space,
// and the word left over would be an ordinary one ("net revenue" is not .NET). The boundaries are SkillVocabulary's on the
// server, where "+ # ." count as letters, so ".NET" is not in "ASP.NET" either.
const symbolLed = (name) => /^[^a-z0-9]/i.test(name);
function symbolPattern(name) {
  let re = "(?<![a-z0-9+#.])";
  for (const ch of name) re += /[a-z0-9]/i.test(ch) ? ch : ch === " " || ch === "-" ? "[\\s-]+" : "\\" + ch;
  return new RegExp(`${re}(?![a-z0-9+#]|\\.[a-z0-9])`, "i");
}

// A skill of the server's vocabulary (kind "skill") is in a line when its name or one of its aliases is, its words side by
// side ("k8s" counts for Kubernetes); any other phrase as inLine says.
export function hasKeyword(k, line) {
  if (k.kind !== "skill") return inLine(k.phrase, line);
  const l = words(line);
  return [k.phrase, ...(k.aliases ?? [])].some((name) => {
    if (symbolLed(name)) return symbolPattern(name).test(line);
    const p = words(name);
    return p.length > 0 && l.some((_, i) => p.every((w, j) => l[i + j] === w));
  });
}

// Skills first, then phrases, each in score order (the server sends them so; an older answer may not).
const skillsFirst = (keywords) => [...keywords].sort((a, b) => (a.kind === "skill" ? 0 : 1) - (b.kind === "skill" ? 0 : 1));

// The keywords split into the ones some line of the resume has and the ones none has, skills first, each list in score order.
export function groupKeywords(keywords, lines) {
  const found = [], missing = [];
  for (const k of skillsFirst(keywords)) (lines.some((l) => hasKeyword(k, l)) ? found : missing).push(k);
  return { found, missing, total: keywords.length };
}
export const keywordCountLine = (g) => `${g.found.length} of ${g.total} keyword${g.total === 1 ? "" : "s"} from this posting ${g.found.length === 1 ? "is" : "are"} in your resume.`;

// What a line is worth to this posting: the sum of the scores of the keywords it has. The move-up suggestions rank on it.
export const keywordScore = (keywords) => (line) => keywords.reduce((sum, k) => sum + (hasKeyword(k, line) ? k.score : 0), 0);

// The missing keywords to ask about, at most `max` by score, leaving out any the skill questions already cover: the same
// words as a skill name, or a phrase the skill patterns read as a skill the posting names.
export function keywordAsks(missing, named, mentions, max = 10) {
  const same = new Set(named.map((n) => words(n).join(" ")));
  const out = [];
  for (const k of [...missing].sort((a, b) => b.score - a.score)) {
    if (out.length >= max) break;
    const key = words(k.phrase).join(" ");
    if (!key || same.has(key) || mentions(k.phrase).some((n) => named.includes(n)) || out.some(([p]) => words(p).join(" ") === key)) continue;
    out.push([k.phrase, "From this posting"]);
  }
  return out;
}

const valid = (d) => Array.isArray(d?.keywords) && d.keywords.every((k) => typeof k?.phrase === "string" && typeof k.score === "number" && Number.isFinite(k.score));

// Fetches each job's keywords once per page session and keeps them in memory. `load` starts the fetch (only for a signed-in
// account's own resume on a live posting) and `peek` reads what is there: the keywords, or null while loading, after an error,
// or for the sample resume, so the caller falls back to the skill patterns. `onReady` re-renders when an answer arrives.
export function createKeywords({ get, onReady = () => {} }) {
  const memo = new Map();
  const applies = (job, own) => !!(own && job?.live && job.id);
  return {
    load(job, own) {
      if (!applies(job, own) || memo.has(job.id)) return;
      memo.set(job.id, { status: "loading" });
      Promise.resolve().then(() => get(`/api/jobs/${encodeURIComponent(job.id)}/keywords`, { quiet: true }))
        .then((d) => memo.set(job.id, valid(d) ? { status: "ready", keywords: d.keywords.map(({ phrase, score, section, kind, aliases }) => ({
          phrase, score, section, kind: kind === "skill" ? "skill" : "phrase",
          aliases: Array.isArray(aliases) ? aliases.filter((a) => typeof a === "string") : [] })) } : { status: "error" }),
          () => memo.set(job.id, { status: "error" }))
        .then(() => onReady(job.id));
    },
    peek(job, own) {
      const m = applies(job, own) ? memo.get(job.id) : null;
      return m?.status === "ready" && m.keywords.length ? m.keywords : null;
    },
  };
}
