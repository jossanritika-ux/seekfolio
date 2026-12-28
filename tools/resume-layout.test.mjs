// resume-layout.js: line kinds, the repair of lines stored before the PDF line-merge fix, and the preview and download
// markup, the resume parser's bullets, and the fit card's pin rule (fit-layout.js). Fake data only.
// Run with: node --test tools/resume-layout.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { JSDOM } from "jsdom";
import { classify, repairLines, roleParts, resumeMarkup, resumeDocHtml, bulletOf } from "../seekfolio-site/resume-layout.js";
import { pdfItemLines, docxXmlLines } from "../seekfolio-site/resume-parse.js";
import { RESUME } from "../seekfolio-site/tests/fixtures/synthetic-resume.mjs";
import { RESUME_LINES } from "../seekfolio-site/data.js";
import { fitPinned, FIT_CLEAR, FIT_RULES_MIN } from "../seekfolio-site/fit-layout.js";

// Shaped like the owner's PDF as the old parser stored it: the summary and one bullet still broken at the PDF's rows.
const OLD = [
  "Alex Example",
  "PRODUCT DESIGNER & BUILDER",
  "Seattle, WA | alex@example.com | 555-0100 | alexexample.design",
  "PROFESSIONAL SUMMARY",
  "Product Designer with 6+ years of experience leading 0-to-1 product",
  "development and end-to-end design across consumer and B2B products, with",
  "a focus on research and systems.",
  "EXPERIENCE",
  "Product Designer & Builder | Example Studio (Self-employed)  Sep 2026 – Present",
  "• Designed and shipped a job search assistant used by early testers across",
  "web and mobile.",
  "• Built the design system.",
  "Senior Product Designer | Northwind Apps  Jul 2024 – Aug 2025",
  "- Led the checkout redesign.",
  "1. Ran 20 interviews",
  "EDUCATION",
  "State University | B.A. Design  2014 - 2018",
  "SKILLS",
  "Figma, Prototyping, Design systems",
];
const SUMMARY = "Product Designer with 6+ years of experience leading 0-to-1 product development and end-to-end design across consumer and B2B products, with a focus on research and systems.";
const FIXED = [...OLD.slice(0, 4), SUMMARY, OLD[7], OLD[8], "• Designed and shipped a job search assistant used by early testers across web and mobile.", ...OLD.slice(11)];

test("each line gets its kind: name, headline, contact, headings, roles with dates, bullets, text", () => {
  assert.deepEqual(classify(OLD), ["name", "headline", "contact", "heading", "text", "text", "text", "heading", "role", "bullet", "text", "bullet", "role", "bullet", "bullet", "heading", "role", "heading", "text"]);
  assert.deepEqual(classify(["Alex Example", "Product Designer", "alex@example.com", "Experience", "Northwind Apps | Designer", "2019 - 2022", "Skills"]),
    ["name", "headline", "contact", "heading", "text", "role", "heading"]);
  assert.equal(bulletOf("• One"), "• "); assert.equal(bulletOf("- One"), "- "); assert.equal(bulletOf("1. One"), "1. "); assert.equal(bulletOf("10% more"), "");
  assert.deepEqual(roleParts(OLD[8]), { role: "Product Designer & Builder | Example Studio (Self-employed)", sep: "  ", dates: "Sep 2026 – Present" });
  assert.deepEqual(roleParts("Northwind Apps | Senior Product Designer | Jan 2021 - Present"), { role: "Northwind Apps | Senior Product Designer", sep: " | ", dates: "Jan 2021 - Present" });
  // The sample resume shows its name apart, so its first line is the headline.
  assert.deepEqual(classify(RESUME_LINES, { name: false }).slice(0, 4), ["headline", "contact", "contact", "heading"]);
});

test("repair joins the broken summary and the wrapped bullet, and leaves headings, roles and bullets alone", () => {
  assert.deepEqual(repairLines(OLD), FIXED);
});

test("repair is idempotent and does not touch resumes read by the current parser", () => {
  assert.deepEqual(repairLines(FIXED), FIXED);
  assert.deepEqual(repairLines(RESUME), RESUME, "synthetic resume: bullet-like lines without markers stay apart");
  assert.deepEqual(repairLines(RESUME_LINES), RESUME_LINES);
  const pit = (str, x, y, width = str.length * 5.5, height = 11) => ({ str, width, height, transform: [height, 0, 0, height, x, y] });
  const parsed = pdfItemLines([
    pit("Alex Example", 50, 760, 150, 22), pit("Product Designer", 50, 735, 90, 14),
    pit("alex@example.com | 555-0100", 50, 715, 200), pit("SUMMARY", 50, 680, 45, 12),
    pit("Product Designer with 6+ years of experience leading 0-to-1 product", 50, 660, 500),
    pit("development across consumer web and mobile products.", 50, 647, 300),
    pit("EXPERIENCE", 50, 600, 60, 12), pit("Senior Designer, Example Co", 50, 582, 140), pit("2020 – Present", 480, 582, 70),
    pit("• Led the redesign of the onboarding flow", 50, 566, 300), pit("• Built a design system", 50, 553, 200),
  ]);
  assert.equal(parsed.length, 9);
  assert.deepEqual(repairLines(parsed), parsed);
});

const doc = (html) => new JSDOM(`<div id="r">${html}</div>`).window.document.getElementById("r");

test("preview markup: one element per line with its data-i and kind class; bullets in a list keep their marker in data-pre", () => {
  const r = doc(resumeMarkup(FIXED, { attrs: (i) => ({ cls: i === 4 ? "hl" : "", attrs: 'contenteditable="true" data-a="lineedit"' }) }));
  const els = [...r.querySelectorAll(".ln")];
  assert.deepEqual(els.map((e) => +e.dataset.i), FIXED.map((_, i) => i));
  assert.deepEqual(els.map((e) => [...e.classList].find((c) => c.startsWith("r-"))), classify(FIXED).map((k) => "r-" + k));
  assert.ok(els[4].classList.contains("hl"));
  assert.ok(els.every((e) => e.getAttribute("contenteditable") === "true"));
  assert.equal(r.querySelectorAll("ul.r-list").length, 2);
  assert.equal(r.querySelector("h3.r-heading").textContent, "PROFESSIONAL SUMMARY");
  // What an edit reads back (data-pre + textContent) is the line exactly.
  els.forEach((e, i) => assert.equal((e.dataset.pre || "") + e.textContent, FIXED[i]));
  assert.equal(els[6].querySelector(".r-dates").textContent, "Sep 2026 – Present");
  assert.equal(els[7].tagName, "LI"); assert.equal(els[7].textContent, "Designed and shipped a job search assistant used by early testers across web and mobile.");
  assert.doesNotMatch(resumeMarkup(["<b>x</b>"]), /<b>x/);
});

test("Word and PDF body: name, headings, bold role with italic dates, bullet lists", () => {
  const r = doc(resumeDocHtml(FIXED));
  assert.equal(r.querySelector("h1.r-name").textContent, "Alex Example");
  assert.deepEqual([...r.querySelectorAll("h2.r-heading")].map((e) => e.textContent), ["PROFESSIONAL SUMMARY", "EXPERIENCE", "EDUCATION", "SKILLS"]);
  assert.equal(r.querySelector("p.r-role-line b").textContent, "Product Designer & Builder | Example Studio (Self-employed)");
  assert.equal(r.querySelector("p.r-role-line i").textContent, "Sep 2026 – Present");
  assert.deepEqual([...r.querySelectorAll("ul.r-list")].map((u) => u.children.length), [2, 2]);
  assert.equal(r.querySelector("ul.r-list li").textContent, "Designed and shipped a job search assistant used by early testers across web and mobile.");
  assert.equal(doc(resumeDocHtml(RESUME_LINES, { name: "Sam Sample", named: false })).querySelector("h1.r-name").textContent, "Sam Sample");
});

test("pdf: bullet glyphs from a symbol font, or as their own item, become a leading •", () => {
  const pit = (str, x, y, width = str.length * 5.5, height = 11) => ({ str, width, height, transform: [height, 0, 0, height, x, y] });
  assert.deepEqual(pdfItemLines([
    pit("EXPERIENCE", 50, 700, 60, 12),
    pit("", 50, 680, 4), pit("Led the redesign", 62, 680, 100),
    pit("", 50, 666, 4), pit("Built a library", 62, 666, 100),
    pit("▪", 50, 652, 4), pit("Ran research", 62, 652, 100),
    pit("●", 50, 639.5, 4), pit("Mentored designers", 62, 638, 100),
    pit("•", 50, 625, 4), pit("Shipped it", 54, 625, 60),
  ]), ["EXPERIENCE", "• Led the redesign", "• Built a library", "• Ran research", "• Mentored designers", "• Shipped it"]);
});

test("docx: list paragraphs (w:numPr) start with •", () => {
  const p = (t, list) => `<w:p>${list ? '<w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr>' : ""}<w:r><w:t>${t}</w:t></w:r></w:p>`;
  assert.deepEqual(docxXmlLines(`<w:body>${p("EXPERIENCE")}${p("Led the redesign", true)}${p("• Already marked", true)}${p("Plain text")}</w:body>`),
    ["EXPERIENCE", "• Led the redesign", "• Already marked", "Plain text"]);
});

test("fit card: the footer is pinned only while the rules keep at least 260px (heights 600, 700, 800, 1000)", () => {
  assert.equal(FIT_CLEAR, 92); assert.equal(FIT_RULES_MIN, 260);
  // About 120px: the compact "Tailor resume" footer (checks row, one line, two buttons side by side). About 310px: the
  // "ready" footer with its two radios and six buttons.
  const TOP = 80, FOOT = 120, DONE_FOOT = 310;
  assert.deepEqual([600, 700, 800, 1000].map((h) => fitPinned(h, TOP, FOOT)), [true, true, true, true]);
  assert.deepEqual([600, 700, 800, 1000].map((h) => fitPinned(h, TOP, DONE_FOOT)), [false, false, true, true]);
  assert.equal(fitPinned(600, TOP, 200), false, "a 200px footer at 600px would leave 228px of rules");
  // Pinned means the rules area really is >= 260px; natural means nothing is pinned over them.
  for (const h of [600, 700, 800, 1000]) for (const f of [FOOT, DONE_FOOT]) if (fitPinned(h, TOP, f)) assert.ok(h - TOP - FIT_CLEAR - f >= 260);
});
