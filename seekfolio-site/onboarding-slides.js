// The left panel of each onboarding step: how job fit works and what every field on the step is for.
// Pure data plus one render function, so it can be tested without the app. Every claim here is checked
// against the code it describes (app.js, live.js fitFor, job-fields.js placeOk, sync.js).

export const SLIDE_STEPS = ["welcome", "resume", "check", "rules", "finding", "ready"];

const mark = { fit: ["✓", "ok"], miss: ["✗", "bad"], unknown: ["?", "unk"] };
const jobCard = (rows) => `<div class="onb-art-card"><div class="onb-art-top"><span class="onb-art-mono">PD</span><span class="onb-art-lines"><span></span><span></span></span></div>${rows.map(([name, state]) => `<div class="onb-art-row"><span>${name}</span><span class="onb-art-mark ${mark[state][1]}">${mark[state][0]}</span></div>`).join("")}</div>`;

const ART = {
  welcome: `<div class="onb-art-boards">${["Company job board", "Company job board", "Company job board"].map((b, i) => `<div class="onb-art-board"><span class="onb-art-mono">${"ABC"[i]}</span><span>${b}</span><span class="onb-art-dot"></span></div>`).join("")}</div>`,
  resume: `<div class="onb-art-page"><span class="h"></span>${'<span></span>'.repeat(3)}<span class="h"></span>${'<span></span>'.repeat(4)}</div>`,
  check: `<div class="onb-art-card">${["Name", "Title", "Location", "Skills"].map((n) => `<div class="onb-art-row"><span>${n}</span><span class="onb-art-field"></span></div>`).join("")}</div>`,
  rules: jobCard([["Level", "fit"], ["Experience", "fit"], ["Location", "unknown"], ["Salary", "miss"], ["Skills", "fit"]]),
  finding: jobCard([["Level", "fit"], ["Experience", "unknown"], ["Location", "fit"], ["Salary", "unknown"]]),
  ready: `<div class="onb-art-card"><div class="onb-art-row"><span>You approve each change</span><span class="onb-art-mark ok">✓</span></div><div class="onb-art-row"><span>Apply on the company site</span><span class="onb-art-mark ok">↗</span></div></div>`,
};

export const SLIDES = {
  welcome: {
    headline: "Jobs that fit you, from the companies themselves",
    text: () => "SeekFolio reads the public job boards companies publish and checks every posting against the rules you set. You apply on the company’s own site.",
  },
  resume: {
    headline: "Your resume fills in your profile",
    text: (real) => real
      ? "Your PDF or Word file (up to 5 MB) is read in your browser. The file itself is never stored. If you agree, the text is saved to your account, encrypted, so you can tailor it for each job."
      : "Your PDF or Word file (up to 5 MB) is read in your browser. The file itself is never uploaded. With the sample data, the text stays in this browser.",
  },
  check: {
    headline: "Check what we found",
    text: () => "Fix anything that’s off before you continue. None of these details change your rules: you set those on the next step.",
    fields: [
      ["Name", "greets you in SeekFolio"],
      ["Current title", "saved with your profile"],
      ["Location", "saved with your profile; where you want to work is a rule on the next step"],
      ["Years", "saved with your profile; the experience you compare postings with is a rule on the next step"],
      ["Portfolio", "saved with your profile; cover letters use the work links in Profile"],
      ["Email", "saved with your profile; messages go from the account you sign in with"],
      ["Skills", "the skills you can tick as must-haves in your fit rules, and on each posting, which of the skills it names you have"],
    ],
  },
  rules: {
    headline: "Rules decide what fits",
    text: () => "Job titles and your country, state and city decide which postings you see. Every other rule marks a posting ✓ fits, ✗ doesn’t, or ? not stated, and you can sort your list by how many fit.",
    fields: [
      ["Job titles", "a posting shows when its title matches any title you pick; pick none to see all"],
      ["Level", "read from the posting’s title, such as Senior or Staff; ? when the title doesn’t say"],
      ["Experience", "fits when the years a posting asks for are no more than yours"],
      ["Location", "remote, hybrid or on-site, checked against where the posting says the work is"],
      ["Country, state and city", "postings in other places are not shown"],
      ["Work setup", "noted for now; the Location rule is what checks remote, hybrid or on-site"],
      ["Salary floor", "fits when the top of a posting’s pay range reaches your floor; no pay listed shows ?"],
      ["Work authorization", "if you need sponsorship, a posting that says it doesn’t sponsor shows ✗, and one that doesn’t say shows ?"],
      ["Must-have skills", "a posting must mention every skill you tick, so tick up to 5 that matter most"],
    ],
  },
  finding: {
    headline: "Checking every posting",
    text: () => "Each posting is read for level, years, location, pay and skills. If it doesn’t state the level, years, location or pay, you’ll see ? rather than a guess. Skills are found by keyword, so a skill it doesn’t mention shows ✗.",
  },
  ready: {
    headline: "You stay in control",
    text: () => "You approve every change to your resume, and nothing untrue is added. You apply on the company’s site; SeekFolio never applies for you.",
  },
};

// The panel for one step: the full slide (wide screens) and a compact card with a closed disclosure (narrow screens).
// `fade` is set when the step has just changed (not on every re-render). CSS shows one of the two; the hidden one is display:none, so assistive tech reads it once.
export function renderSlide({ step, real = false, esc, fade = false }) {
  const s = SLIDES[step]; if (!s) return "";
  const i = SLIDE_STEPS.indexOf(step);
  const text = `<p class="onb-slide-p">${esc(s.text(real))}</p>`;
  const fields = s.fields ? `<h3 class="onb-slide-sub">What each field does</h3><dl class="onb-fields">${s.fields.map(([k, v]) => `<div><dt>${esc(k)}</dt><dd>${esc(v)}</dd></div>`).join("")}</dl>` : "";
  const dots = `<div class="onb-dots" aria-hidden="true">${SLIDE_STEPS.map((_, n) => `<span class="${n === i ? "on" : ""}"></span>`).join("")}</div>`;
  return `<aside class="onb-panel" aria-label="How this step works"><div class="onb-slide${fade ? " fade" : ""}" data-slide="${step}">
    <div class="onb-full"><div class="onb-art" aria-hidden="true">${ART[step]}</div><h2 class="onb-slide-h">${esc(s.headline)}</h2>${text}${fields}${dots}</div>
    <div class="onb-compact"><h2 class="onb-slide-h">${esc(s.headline)}</h2><details class="onb-more"><summary>How this works</summary>${text}${fields}</details></div>
  </div></aside>`;
}
