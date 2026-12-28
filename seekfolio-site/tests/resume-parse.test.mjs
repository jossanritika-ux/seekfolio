import test from "node:test";
import assert from "node:assert/strict";
import { deflateRawSync } from "node:zlib";
import { extractText, guessProfile, docxXmlLines, pdfItemLines, ERRORS, MAX_BYTES } from "../resume-parse.js";

const u32 = (n) => { const b = Buffer.alloc(4); b.writeUInt32LE(n); return b; };
const u16 = (n) => { const b = Buffer.alloc(2); b.writeUInt16LE(n); return b; };

// Smallest valid zip: local header + data, central directory, end record.
function zip(entries) {
  const parts = [], central = []; let off = 0;
  for (const [name, data, method] of entries) {
    const raw = Buffer.from(data), body = method === 8 ? deflateRawSync(raw) : raw, nm = Buffer.from(name);
    const local = Buffer.concat([u32(0x04034b50), u16(20), u16(0), u16(method), u32(0), u32(0), u32(body.length), u32(raw.length), u16(nm.length), u16(0), nm, body]);
    central.push(Buffer.concat([u32(0x02014b50), u16(20), u16(20), u16(0), u16(method), u32(0), u32(0), u32(body.length), u32(raw.length), u16(nm.length), u16(0), u16(0), u16(0), u16(0), u32(0), u32(off), nm]));
    parts.push(local); off += local.length;
  }
  const cd = Buffer.concat(central);
  return Buffer.concat([...parts, cd, u32(0x06054b50), u16(0), u16(0), u16(entries.length), u16(entries.length), u32(cd.length), u32(off), u16(0)]);
}
const para = (...runs) => `<w:p><w:pPr><w:jc w:val="left"/></w:pPr>${runs.join("")}</w:p>`;
const run = (t) => `<w:r><w:t xml:space="preserve">${t}</w:t></w:r>`;
const DOC = `<?xml version="1.0"?><w:document xmlns:w="x"><w:body>${[
  para(run("Ritika "), run("Jossan")),
  para(run("Product Designer")),
  para(run("Seattle, WA"), "<w:r><w:tab/></w:r>", run("ritika@example.com"), "<w:r><w:br/></w:r>", run("ritikajossan.design")),
  para(run("Tom &amp; Jerry &lt;3 &#233;")),
  para(run("8+ years of design experience with Figma and Design systems.")),
].join("")}</w:body></w:document>`;
const file = (name, bytes) => ({ name, size: bytes.length, arrayBuffer: async () => bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.length) });
const code = (p) => p.then(() => null, (e) => e.code);

test("docx xml: runs joined, tab and br handled, entities decoded", () => {
  assert.deepEqual(docxXmlLines(DOC), ["Ritika Jossan", "Product Designer", "Seattle, WA ritika@example.com", "ritikajossan.design", "Tom & Jerry <3 é", "8+ years of design experience with Figma and Design systems."]);
});

for (const method of [8, 0]) {
  test(`docx extraction from a zip (${method === 8 ? "deflated" : "stored"})`, async () => {
    const z = zip([["[Content_Types].xml", "<x/>", 0], ["word/document.xml", DOC, method]]);
    const { lines } = await extractText(file("My Resume.DOCX", z));
    assert.equal(lines[0], "Ritika Jossan");
    assert.equal(lines.length, 6);
  });
}

test("docx without word/document.xml is unreadable", async () => {
  assert.equal(await code(extractText(file("a.docx", zip([["other.xml", "<x/>", 8]])))), "unreadable");
});

test("rejects wrong type, wrong magic bytes, oversize, empty text", async () => {
  assert.equal(await code(extractText(file("old.doc", Buffer.from("PK\x03\x04")))), "type");
  assert.equal(await code(extractText(file("pic.png", Buffer.from("x")))), "type");
  assert.equal(await code(extractText(file("fake.pdf", Buffer.from("PK\x03\x04 hello")))), "unreadable");
  assert.equal(await code(extractText(file("fake.docx", Buffer.from("%PDF-1.4 hello")))), "unreadable");
  assert.equal(await code(extractText({ name: "big.pdf", size: MAX_BYTES + 1, arrayBuffer: async () => new ArrayBuffer(0) })), "size");
  assert.equal(await code(extractText(file("blank.docx", zip([["word/document.xml", "<w:document><w:body></w:body></w:document>", 8]])))), "noText");
  assert.match(ERRORS.type, /Save as \.docx or PDF/);
});

test("pdf item grouping: same baseline joined left to right, top to bottom, gaps spaced", () => {
  const it = (str, x, y, width = str.length * 6) => ({ str, width, height: 12, transform: [12, 0, 0, 12, x, y] });
  assert.deepEqual(pdfItemLines([it("Designer", 50, 700), it("Ritika", 50, 740), it("Jossan", 90, 741), it("Seattle,", 50, 680), it("WA", 100, 680), it("", 10, 10)]), ["Ritika Jossan", "Designer", "Seattle, WA"]);
});

const pit = (str, x, y, width = str.length * 5.5, height = 11) => ({ str, width, height, transform: [height, 0, 0, height, x, y] });

test("pdf: a paragraph wrapped by the page becomes one line; name, headline, contact, heading and bullets stay apart", () => {
  const items = [
    pit("Ritika Jossan", 50, 760, 150, 22),
    pit("Product Designer", 50, 735, 90, 14),
    pit("Portfolio | LinkedIn | ritika@example.com | 206-555-0100 | Seattle, WA", 50, 715, 360),
    pit("SUMMARY", 50, 680, 45, 12),
    pit("Product Designer with 6+ years of experience leading 0-to-1 product", 50, 660, 500),
    pit("development and end-to-end design across", 50, 647, 500),
    pit("consumer web and mobile products, from research to launch.", 50, 634, 300),
    pit("EXPERIENCE", 50, 600, 60, 12),
    pit("Senior Designer, Acme Corp", 50, 582, 140), pit("2020 – Present", 480, 582, 70),
    pit("• Led the redesign of the onboarding flow that cut drop-off by a third across", 50, 566, 500),
    pit("web and mobile.", 62, 553, 80),
    pit("• Built a design system used by twelve product teams.", 50, 540, 300),
    pit("◦ Mentored four designers.", 50, 527, 140),
  ];
  assert.deepEqual(pdfItemLines(items), [
    "Ritika Jossan", "Product Designer",
    "Portfolio | LinkedIn | ritika@example.com | 206-555-0100 | Seattle, WA",
    "SUMMARY",
    "Product Designer with 6+ years of experience leading 0-to-1 product development and end-to-end design across consumer web and mobile products, from research to launch.",
    "EXPERIENCE", "Senior Designer, Acme Corp 2020 – Present",
    "• Led the redesign of the onboarding flow that cut drop-off by a third across web and mobile.",
    "• Built a design system used by twelve product teams.", "◦ Mentored four designers.",
  ]);
});

test("pdf: a larger gap between paragraphs keeps them apart", () => {
  assert.deepEqual(pdfItemLines([
    pit("First paragraph runs all the way to the right margin of the page text", 50, 700, 500),
    pit("second paragraph begins after a blank line.", 50, 670, 240),
  ]).length, 2);
});

test("docx: a long paragraph with a soft break stays one line, a short contact break and bullets do not", () => {
  const long = "Product Designer with 6+ years of experience leading 0-to-1 product";
  const xml = `<w:document><w:body>${[
    para(run(long), "<w:r><w:br/></w:r>", run("development across consumer products.")),
    para(run("• One"), "<w:r><w:br/></w:r>", run("• Two")),
  ].join("")}</w:body></w:document>`;
  assert.deepEqual(docxXmlLines(xml), [`${long} development across consumer products.`, "• One", "• Two"]);
});

// pdf.js loads in Node here; only the font-data warning is printed.
test("pdf extraction with the vendored pdf.js", async () => {
  const { mkPdf } = await import("./fixtures/mkpdf.mjs");
  const b = mkPdf(["Ritika Jossan", "Product Designer", "Seattle, WA | ritika@example.com | ritikajossan.design", "8 years of experience in Figma"]);
  const { lines } = await extractText(file("r.pdf", b));
  assert.deepEqual(lines.slice(0, 2), ["Ritika Jossan", "Product Designer"]);
  assert.equal(guessProfile(lines, ["Figma"]).years, "8 years");
});

test("pdf with no text layer says so", async () => {
  const { mkPdf } = await import("./fixtures/mkpdf.mjs");
  assert.equal(await code(extractText(file("scan.pdf", mkPdf([])))), "noText");
});

test("guessProfile finds what is there", () => {
  const lines = docxXmlLines(DOC);
  const p = guessProfile(lines, ["Figma", "Design systems", "Prototyping", "SQL", "Accessibility (WCAG)"]);
  assert.deepEqual(p, { name: "Ritika Jossan", title: "Product Designer", loc: "Seattle, WA", years: "8+ years", site: "ritikajossan.design", email: "ritika@example.com", skills: ["Figma", "Design systems"] });
});

test("guessProfile leaves unknowns empty and never invents", () => {
  const p = guessProfile(["Worked on things at a company", "Used Node.js and Figmatic tools"], ["Figma", "Nod"]);
  assert.deepEqual(p, { name: "", title: "", loc: "", years: "", site: "", email: "", skills: [] });
});

test("guessProfile skips linkedin, ignores emails as sites, matches skills on word boundaries", () => {
  const p = guessProfile(["JANE Q. DOE", "Senior UX Researcher | Austin, Texas", "linkedin.com/in/jane  https://jane.dev/work  jane@jane.dev", "5 years' experience", "SQL, Figma; Prototyping."], ["sql", "Figma", "Prototyping", "Proto"]);
  assert.equal(p.name, "JANE Q. DOE");
  assert.equal(p.title, "Senior UX Researcher");
  assert.equal(p.loc, "Austin, Texas");
  assert.equal(p.site, "jane.dev/work");
  assert.equal(p.email, "jane@jane.dev");
  assert.equal(p.years, "5 years");
  assert.deepEqual(p.skills, ["sql", "Figma", "Prototyping"]);
});
