// The Tailor page's posting keywords matched against an uploaded resume, in the browser. No page needed.
// Run with: node --test seekfolio-site/tests/tailor-keywords.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { words, inLine, hasKeyword, groupKeywords, keywordCountLine, keywordScore, keywordAsks, createKeywords } from "../tailor-keywords.js";
import { moveUps, moveUpsBy, isHeading } from "../tailor-lines.js";
import { tailorSkillsIn } from "../skill-patterns.js";
import { createApi } from "../api.js";
import { RESUME } from "./fixtures/synthetic-resume.mjs";

// A synthetic answer of GET /api/jobs/{id}/keywords for a design posting, in score order.
const KEYWORDS = [
  { phrase: "product analytics", score: 1, section: "required" },
  { phrase: "design systems", score: 0.8, section: "required" },
  { phrase: "usability issue", score: 0.7, section: "required" },
  { phrase: "checkout flow", score: 0.65, section: "other" },
  { phrase: "a/b testing", score: 0.6, section: "preferred" },
  { phrase: "sql", score: 0.55, section: "required" },
  { phrase: "component library", score: 0.5, section: "other" },
  { phrase: "figma", score: 0.45, section: "required" },
  { phrase: "cohort analysis", score: 0.4, section: "preferred" },
  { phrase: "mentored designer", score: 0.3, section: "other" },
  { phrase: "growth experiment", score: 0.2, section: "preferred" },
  { phrase: "quarterly result", score: 0.1, section: "other" },
];
const job = { id: "gh-northwind-1", live: true };

test("words are normalised like the server: case, punctuation, hyphen and space, simple plurals", () => {
  assert.deepEqual(words("Cross-functional  Design Systems"), ["cross", "functional", "design", "system"]);
  assert.deepEqual(words("Companies' processes, analytics & boxes"), ["company", "process", "analytics", "box"]);
  assert.deepEqual(words("A/B tests in C++ and C#"), ["a", "b", "test", "in", "c++", "and", "c#"]);
  assert.deepEqual(words("You’ll use SQL"), ["youll", "use", "sql"]);
});

test("a keyword is in a line when its word is, or when all its words are in that one line", () => {
  assert.ok(inLine("figma", RESUME[10]));
  assert.ok(inLine("design systems", RESUME[8]), "plural on one side only");
  assert.ok(inLine("usability issue", RESUME[10]), "words apart, same line");
  assert.ok(inLine("cross functional", "Led cross-functional reviews"), "hyphen equals space");
  assert.equal(groupKeywords([KEYWORDS[0]], ["Product designer", "with analytics"]).found.length, 0, "the words are on two lines, so no");
  assert.ok(!inLine("checkout flow", RESUME[4]));
  assert.ok(!inLine("sql", "MySQL and PostgreSQL"), "a whole word only");
});

test("the keywords are split into in and not in the resume, and the count line agrees with the lists", () => {
  const g = groupKeywords(KEYWORDS, RESUME);
  assert.deepEqual(g.found.map((k) => k.phrase), ["design systems", "usability issue", "checkout flow", "component library", "figma", "mentored designer", "quarterly result"]);
  assert.deepEqual(g.missing.map((k) => k.phrase), ["product analytics", "a/b testing", "sql", "cohort analysis", "growth experiment"]);
  assert.equal(g.found.length + g.missing.length, KEYWORDS.length);
  assert.equal(keywordCountLine(g), "7 of 12 keywords from this posting are in your resume.");
  assert.equal(keywordCountLine(groupKeywords(KEYWORDS.slice(0, 1), ["Product analytics"])), "1 of 1 keyword from this posting is in your resume.");
});

test("missing keywords join the questions: top 10 by score, without the skills already asked", () => {
  const named = ["Product analytics", "A/B testing", "SQL", "Figma", "Design systems"];
  const asks = keywordAsks(groupKeywords(KEYWORDS, RESUME).missing, named, tailorSkillsIn);
  assert.deepEqual(asks, [["cohort analysis", "From this posting"], ["growth experiment", "From this posting"]]);
  const many = Array.from({ length: 14 }, (_, i) => ({ phrase: `skill${i} thing`, score: 1 - i / 20 }));
  const top = keywordAsks(many, [], tailorSkillsIn);
  assert.equal(top.length, 10);
  assert.deepEqual(top.map(([p]) => p), many.slice(0, 10).map((k) => k.phrase));
  assert.deepEqual(keywordAsks([{ phrase: "design system", score: 1 }, { phrase: "Design-systems", score: 0.5 }], [], tailorSkillsIn).length, 1, "duplicates collapse");
});

test("move-ups rank lines by their keyword scores, within a section, disjoint, never the skills line", () => {
  const lines = ["EXPERIENCE", "Acme | Designer | 2019 - 2021", "Ran weekly planning", "Built the component library", "Owned the checkout flow redesign",
    "SKILLS", "Figma, Sketch, Prototyping"];
  const swaps = moveUpsBy(lines, keywordScore(KEYWORDS), 6);
  // "checkout flow" (0.65) beats "component library" (0.5): the best line goes to the top of the block.
  assert.deepEqual(swaps, [{ line: 2, with: 4 }]);
  const all = swaps.flatMap((s) => [s.line, s.with]);
  assert.equal(new Set(all).size, all.length);
  assert.ok(!all.includes(6));
  // The fixed skill list sees neither phrase, so it suggests nothing here: the keywords are what moved the line.
  assert.deepEqual(moveUps(lines, ["Figma", "SQL"], tailorSkillsIn, 6), []);
  // On the fixture: lines stay inside the block under their job line, and the skills line is never used.
  for (const { line, with: to } of moveUpsBy(RESUME, keywordScore(KEYWORDS), 16)) {
    assert.ok(line > 6 && to > 6 && line < 13 && to < 13 && !isHeading(RESUME[line]));
    assert.ok(keywordScore(KEYWORDS)(RESUME[to]) > keywordScore(KEYWORDS)(RESUME[line]));
  }
});

// A synthetic answer of the vocabulary-first server: skills with their aliases, then a few phrases.
const SKILLED = [
  { phrase: "edge hardware", score: 0.4, section: "required", kind: "phrase", aliases: [] },
  { phrase: "Kubernetes", score: 1, section: "required", kind: "skill", aliases: ["k8s"] },
  { phrase: "agent", score: 0.4, section: "preferred", kind: "phrase", aliases: [] },
  { phrase: "Amazon Web Services", score: 0.8, section: "required", kind: "skill", aliases: ["AWS"] },
  { phrase: "C++", score: 0.7, section: "required", kind: "skill", aliases: ["cpp"] },
  { phrase: "Node.js", score: 0.6, section: "other", kind: "skill", aliases: ["NodeJS"] },
];

test("a skill matches the resume by its name or an alias, words side by side", () => {
  const [, k8s, , aws, cpp, node] = SKILLED;
  assert.ok(hasKeyword(k8s, "Ran 40 services on k8s"), "alias");
  assert.ok(hasKeyword(k8s, "Kubernetes operators"));
  assert.ok(hasKeyword(aws, "Moved billing to AWS"), "alias of a three-word name");
  assert.ok(!hasKeyword(aws, "Amazon seller tools and web services"), "the words apart are not the name");
  assert.ok(hasKeyword(cpp, "C++ and Rust"));
  assert.ok(!hasKeyword(cpp, "C and Rust"));
  assert.ok(hasKeyword(node, "APIs in Node.js"));
  assert.ok(hasKeyword(node, "nodejs services"));
  assert.ok(hasKeyword(SKILLED[0], "Bring-up of edge-hardware boards"), "a phrase still matches like inLine");
  assert.ok(!hasKeyword({ phrase: "Kubernetes", kind: "phrase" }, "k8s"), "a phrase has no aliases");
});

test("a skill whose name starts with a symbol needs that symbol in the line, not the bare word", () => {
  const dotnet = { phrase: ".NET", score: 1, kind: "skill", aliases: ["dotnet"] };
  const aspnet = { phrase: "ASP.NET", score: 1, kind: "skill", aliases: [] };
  const core = { phrase: ".NET Core", score: 1, kind: "skill", aliases: [] };
  assert.ok(!hasKeyword(dotnet, "Net revenue growth"), "a bare net is not .NET");
  assert.ok(!hasKeyword(dotnet, "Grew net revenue 30% and net margin"), "nor anywhere else in the line");
  assert.ok(hasKeyword(dotnet, "Built services in .NET"));
  assert.ok(hasKeyword(dotnet, "Rewrote the billing API in .net 8"));
  assert.ok(hasKeyword(dotnet, "dotnet and C#"), "the alias is an ordinary word match");
  assert.ok(!hasKeyword(dotnet, "Shipped on ASP.NET"), ".NET is not inside a longer name");
  assert.ok(hasKeyword(aspnet, "Shipped on ASP.NET"));
  assert.ok(hasKeyword(core, "Ported to .NET Core"));
  assert.ok(!hasKeyword(core, "Net core services"));
});

test("a skill whose name ends with a symbol is not matched by its letters alone", () => {
  const cpp = { phrase: "C++", score: 1, kind: "skill", aliases: ["cpp"] };
  const csharp = { phrase: "C#", score: 1, kind: "skill", aliases: [] };
  const node = { phrase: "Node.js", score: 1, kind: "skill", aliases: ["NodeJS"] };
  const cicd = { phrase: "CI/CD", score: 1, kind: "skill", aliases: ["continuous integration"] };
  const objc = { phrase: "Objective-C", score: 1, kind: "skill", aliases: [] };
  assert.ok(!hasKeyword(cpp, "Graded C in the course"), "C alone is not C++");
  assert.ok(hasKeyword(cpp, "Wrote C++ for five years"));
  assert.ok(hasKeyword(cpp, "cpp and rust"));
  assert.ok(!hasKeyword(csharp, "Section C of the report"));
  assert.ok(hasKeyword(csharp, "C# and F# services"));
  assert.ok(!hasKeyword(node, "node tooling"), "node alone is not Node.js");
  assert.ok(hasKeyword(node, "APIs in Node.js"), "node.js is");
  assert.ok(hasKeyword(node, "nodejs workers"), "and so is nodejs, by the alias");
  assert.ok(!hasKeyword(cicd, "A cd of the ci results"), "one half is not CI/CD");
  assert.ok(hasKeyword(cicd, "Owned CI/CD for the team"));
  assert.ok(hasKeyword(cicd, "Owned CI / CD for the team"));
  assert.ok(!hasKeyword(objc, "The objective was growth"));
  assert.ok(hasKeyword(objc, "Objective-C and Swift"));
});

test("skills are shown before phrases, found and missing alike, and score by their aliases too", () => {
  const g = groupKeywords(SKILLED, ["Kubernetes (k8s) on AWS", "Edge hardware bring-up"]);
  assert.deepEqual(g.found.map((k) => k.phrase), ["Kubernetes", "Amazon Web Services", "edge hardware"]);
  assert.deepEqual(g.missing.map((k) => k.phrase), ["C++", "Node.js", "agent"]);
  assert.equal(keywordScore(SKILLED)("Shipped on AWS with cpp"), 0.8 + 0.7);
});

test("the kind and aliases of an answer are kept, and a missing or odd one is a plain phrase", async () => {
  const answer = [{ phrase: "Kubernetes", score: 1, section: "required", kind: "skill", aliases: ["k8s", 3] },
    { phrase: "growth surface", score: 0.5, section: "required" }];
  const kw = createKeywords({ get: async () => ({ keywords: answer, openPostings: 10 }) });
  kw.load(job, RESUME);
  await settle(); await settle();
  assert.deepEqual(kw.peek(job, RESUME), [
    { phrase: "Kubernetes", score: 1, section: "required", kind: "skill", aliases: ["k8s"] },
    { phrase: "growth surface", score: 0.5, section: "required", kind: "phrase", aliases: [] },
  ]);
});

// A fetch that records every call and answers from a table.
function recorder(answer) {
  const calls = [];
  const fetchImpl = async (path, init) => { calls.push({ path, ...init }); return answer(path); };
  const session = { csrf: async () => "c", reset() {}, onSignedOut() {}, onApiUnavailable() {} };
  return { calls, api: createApi({ fetchImpl, session }) };
}
const json = (status, body) => ({ status, ok: status >= 200 && status < 300, json: async () => body });
const settle = () => new Promise((r) => setTimeout(r, 0));

test("the only request is GET /api/jobs/{id}/keywords with no body, once per job, and no resume text goes out", async () => {
  const { calls, api } = recorder(() => json(200, { keywords: KEYWORDS, openPostings: 8300 }));
  let ready = 0;
  const kw = createKeywords({ get: api.get, onReady: () => ready++ });
  assert.equal(kw.peek(job, RESUME), null, "nothing before the load");
  kw.load(job, RESUME);
  assert.equal(kw.peek(job, RESUME), null, "nothing while loading: the page uses the skill patterns");
  await settle(); await settle();
  kw.load(job, RESUME); kw.load(job, RESUME);
  await settle();
  assert.equal(calls.length, 1);
  assert.equal(calls[0].method, "GET");
  assert.equal(calls[0].path, "/api/jobs/gh-northwind-1/keywords");
  assert.equal(calls[0].body, undefined);
  assert.equal(calls[0].credentials, "same-origin");
  const sent = JSON.stringify(calls);
  for (const line of RESUME) assert.ok(!sent.includes(line), "no resume line in the request");
  assert.equal(ready, 1);
  assert.deepEqual(kw.peek(job, RESUME).map((k) => k.phrase), KEYWORDS.map((k) => k.phrase));
});

test("any error, or an answer of the wrong shape, falls back silently to the skill patterns", async () => {
  for (const answer of [() => json(500, {}), () => json(404, { error: "not_found" }), () => { throw new TypeError("offline"); },
    () => json(200, { keywords: "nope" }), () => json(200, { keywords: [{ phrase: 1 }] })]) {
    const { calls, api } = recorder(answer);
    let ready = 0;
    const kw = createKeywords({ get: api.get, onReady: () => ready++ });
    kw.load(job, RESUME);
    await settle(); await settle(); await settle();
    assert.equal(kw.peek(job, RESUME), null);
    assert.equal(ready, 1);
    kw.load(job, RESUME);
    await settle();
    assert.equal(calls.length, 1, "an error is not retried in the same session");
  }
});

// The API caps the two database scans that walk every open posting (jobs/ScanLimiter) and answers 200 with
// an empty list when one cannot run, rather than 500: the Tailor page's "not available yet". The browser
// has to read that as "use the skill patterns", and must not take it for an error on the next posting.
test("a degraded 200 with no keywords falls back to the skill patterns, like a scan that could not run", async () => {
  const { calls, api } = recorder(() => json(200, { keywords: [], openPostings: 0 }));
  let ready = 0;
  const kw = createKeywords({ get: api.get, onReady: () => ready++ });
  kw.load(job, RESUME);
  await settle(); await settle();
  assert.equal(kw.peek(job, RESUME), null, "no keywords, so the page shows what the skill patterns found");
  assert.equal(ready, 1, "the page is still told to re-render: it is an answer, not a failure");
  assert.equal(calls.length, 1);
  kw.load({ id: "gh-northwind-2", live: true }, RESUME);
  await settle(); await settle();
  assert.equal(calls.length, 2, "another posting still asks: the cap is per scan, not a session-wide give-up");
  assert.equal(calls[1].path, "/api/jobs/gh-northwind-2/keywords");
});

test("the sample resume and non-live postings never fetch, so the demo path stays as it is", async () => {
  const { calls, api } = recorder(() => json(200, { keywords: KEYWORDS }));
  const kw = createKeywords({ get: api.get });
  kw.load(job, null);
  kw.load({ id: "northstar", live: false }, RESUME);
  kw.load({ id: "northstar" }, null);
  await settle(); await settle();
  assert.equal(calls.length, 0);
  assert.equal(kw.peek(job, null), null);
  assert.equal(kw.peek({ id: "northstar", live: false }, RESUME), null);
});
