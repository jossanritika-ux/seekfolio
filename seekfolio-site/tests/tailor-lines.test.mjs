// Rule-based tailoring of an uploaded resume: finding the skills line and the "move up" swaps. No page needed.
// Run with: node --test seekfolio-site/tests/tailor-lines.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { findSkillsLine, moveUps, isHeading, emptyNote } from "../tailor-lines.js";
import { tailorSkillsIn, SKILL_PATTERNS } from "../skill-patterns.js";
import { RESUME, POSTING } from "./fixtures/synthetic-resume.mjs";

const named = ["Figma", "Prototyping", "Usability testing", "Design systems", "SQL"];
const words = (lines) => lines.join(" ").split(/[\s,;|·•]+/).filter(Boolean).sort();

test("headings: known names, all-caps lines, not sentences", () => {
  for (const h of ["SKILLS", "Professional Summary", "Work Experience:", "EDUCATION", "PRODUCT DESIGNER | UX/UI DESIGNER"]) assert.ok(isHeading(h), h);
  for (const l of ["Mentored two junior designers", RESUME[4], "Jan 2021 - Present"]) assert.ok(!isHeading(l), l);
});

test("a SKILLS heading followed by a comma line is found, with its own separator", () => {
  const sl = findSkillsLine(RESUME, tailorSkillsIn);
  assert.deepEqual(sl, { at: 16, head: "", sep: ", ", items: ["Figma", "Sketch", "Prototyping", "Design systems", "Usability testing"] });
});

test("other skills-line shapes: labelled, pipe, bullet, semicolon, and an unlabelled line of known skills", () => {
  const find = (lines) => findSkillsLine(lines, tailorSkillsIn);
  assert.deepEqual(find(["Name", "Core skills: Figma | SQL | Research"]), { at: 1, head: "Core skills: ", sep: " | ", items: ["Figma", "SQL", "Research"] });
  assert.deepEqual(find(["TOOLS", "Notes", "Figma • Sketch • Framer"]).sep, " • ");
  assert.deepEqual(find(["Technical Skills", "Figma; SQL; Prototyping"]).sep, "; ");
  assert.deepEqual(find(["Name", "Figma · SQL · Prototyping · Notion"]), { at: 1, head: "", sep: " · ", items: ["Figma", "SQL", "Prototyping", "Notion"] });
  assert.equal(find(["Name", "Led design, research and delivery for the team"]), null, "a sentence with commas is not a skills line");
  assert.equal(find(["Name", "Figma, SQL"]), null, "two known skills without a heading or label is not enough");
});

test("moveUps: the lines naming the posting's skills come first, within the block under the job line", () => {
  const swaps = moveUps(RESUME, named, tailorSkillsIn, 16);
  assert.deepEqual(swaps, [{ line: 7, with: 10 }]);
  for (const { line, with: to } of swaps) {
    assert.ok(line < to);
    const between = (i) => RESUME.slice(Math.min(line, i), Math.max(line, i) + 1);
    assert.ok(!between(to).some((l) => isHeading(l) || /\b20\d\d\b/.test(l)) || between(to)[0] === RESUME[line], "stays in one block");
  }
});

test("moveUps never crosses a heading or a dated job line, and never touches the skills line", () => {
  const lines = ["EXPERIENCE", "Did general work", "Acme | Designer | 2018 - 2020", "Used Figma and SQL daily", "EDUCATION", "Studied Figma and SQL and Prototyping"];
  assert.deepEqual(moveUps(lines, named, tailorSkillsIn), []);
  const sk = ["SKILLS", "Figma, SQL, Prototyping"];
  assert.deepEqual(moveUps(sk, named, tailorSkillsIn, 1), []);
});

test("applying every swap keeps every line and every word", () => {
  const out = [...RESUME];
  for (const { line, with: to } of moveUps(RESUME, named, tailorSkillsIn, 16)) { out[to] = RESUME[line]; out[line] = RESUME[to]; }
  assert.notDeepEqual(out, RESUME);
  assert.deepEqual([...out].sort(), [...RESUME].sort());
  assert.deepEqual(words(out), words(RESUME));
});

test("each line is in at most one swap, so every suggestion can be accepted on its own", () => {
  const lines = ["EXPERIENCE", "a", "Figma", "b", "Figma and SQL", "c", "Figma SQL Prototyping"];
  const swaps = moveUps(lines, named, tailorSkillsIn);
  const all = swaps.flatMap((s) => [s.line, s.with]);
  assert.equal(new Set(all).size, all.length);
  assert.ok(swaps.length >= 1);
});

test("the tailoring list names what a growth posting asks for, and the resume side agrees", () => {
  const want = ["Product analytics", "Funnel and retention analysis", "Growth", "A/B testing", "Enterprise software", "B2B SaaS", "SQL", "HTML/CSS/JavaScript", "Front-end prototyping", "AI tools", "Figma", "Design practice", "Mentoring", "Working with engineering and data", "Stakeholder communication"];
  const found = tailorSkillsIn(POSTING);
  for (const w of want) assert.ok(found.includes(w), `${w} in ${found.join(", ")}`);
  const mine = tailorSkillsIn(RESUME.join("\n"));
  for (const w of ["Product discovery", "User research", "Information architecture", "Interaction design", "Visual design", "Prototyping", "Usability testing", "Design systems", "Figma", "Mentoring"]) assert.ok(mine.includes(w), w);
  assert.ok(!mine.includes("SQL"));
});

test("patterns are word-safe and keep the fit rules' list as it was", () => {
  assert.deepEqual(tailorSkillsIn("MySQLite and sqlalchemy; accessories; pcss"), []);
  assert.deepEqual(tailorSkillsIn("We need retention of talent and engagement with HR"), []);
  assert.equal(SKILL_PATTERNS.length, 13);
  for (const [n] of SKILL_PATTERNS) assert.ok(tailorSkillsIn("figma interaction design prototype design systems accessibility usability testing user research wireframes visual design cross-functional a/b testing SQL B2B").includes(n), n);
});

test("empty state says what was checked and what is left to confirm", () => {
  const k = { live: true, named: ["A", "B", "C", "D", "E", "F", "G", "H", "I"], shown: 7, skillsLine: true };
  assert.equal(emptyNote(k), "Your resume already shows 7 of 9 skills this posting names, and they are already in the best order. 2 are not in your resume: confirm them below if you have them. SeekFolio won’t add experience you don’t have.");
  assert.match(emptyNote({ ...k, shown: 8 }), /1 is not in your resume: confirm it below if you have it\./);
  assert.match(emptyNote({ ...k, shown: 9 }), /^Your resume already shows 9 of 9 skills this posting names, and they are already in the best order\. SeekFolio won’t/);
  assert.match(emptyNote({ ...k, skillsLine: false }), /no skills line SeekFolio can recognise/);
  assert.match(emptyNote({ live: true, named: [], shown: 0 }), /names none of the skills/);
  assert.doesNotMatch(emptyNote(k), /nothing in your resume to reword/);
});
