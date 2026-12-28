// The skills a posting or a resume names, by word-boundary patterns. SKILL_PATTERNS is what the job list's fit rules and the
// API's `signals` use (the Java side replays the same table, see tools/job-text.test.mjs), so it stays as it is.
export const SKILL_PATTERNS = [
  ["Figma", /\bfigma\b/i], ["Interaction design", /interaction design/i], ["Prototyping", /prototyp/i], ["Design systems", /design systems?\b/i],
  ["Accessibility (WCAG)", /accessibility|\bwcag\b/i], ["Usability testing", /usability (test|stud|research)/i], ["User research", /(user|customer) research/i],
  ["Wireframing", /wirefram/i], ["Visual design", /visual design/i], ["Cross-functional collaboration", /cross[- ]functional/i],
  ["A/B testing", /a\/b test|experimentation/i], ["SQL", /\bsql\b/i], ["B2B SaaS", /\bb2b\b|\bsaas\b/i],
];

// The Tailor page of an uploaded resume reads a wider list, on the posting's text and on the resume's lines alike, so the two
// sides count the same way. Every name above is kept; these are added. A skill found only here is offered to the user to
// confirm, never added to the resume on its own.
const EXTRA_PATTERNS = [
  ["Product discovery", /product discovery|continuous discovery|discovery (?:research|work)/i],
  ["Product analytics", /product analytics|\b(?:amplitude|mixpanel)\b/i],
  ["Funnel and retention analysis", /\bfunnels?\b|(?:user|customer|product|cohort) retention|retention (?:analysis|metrics|rates?)|\bcohort analysis\b/i],
  ["Data analysis", /data[- ](?:analysis|analytics|driven|informed)|analy[sz]e (?:data|metrics)|quantitative (?:analysis|research|data)/i],
  ["Growth", /\bgrowth (?:design|strategy|strategies|marketing|experiments?|team|loops?|product)\b|\bproduct[- ]led growth\b/i],
  ["Information architecture", /information architecture/i],
  ["Enterprise software", /\benterprise\b/i],
  ["HTML/CSS/JavaScript", /\bhtml5?\b|\bcss3?\b|\bjavascript\b|\btypescript\b/i],
  ["Front-end prototyping", /front[- ]?end (?:prototyp|develop|code|engineer)|code[- ]based prototyp|coded prototyp|prototyp\w* in code/i],
  ["AI tools", /\bAI[- ](?:powered|assisted|enabled|native|driven|tools?|workflows?|features?|products?)|\b(?:generative|gen) ?AI\b|\bLLMs?\b|large language models?|prompt engineering/i],
  ["Mentoring", /\bmentor(?:ed|ing|ship|s)?\b|\bcoach(?:ing)? (?:designers|junior|the team)/i],
  ["Stakeholder communication", /\bstakeholders?\b|(?:written|verbal|visual|clear|strong|excellent) communication|communicat(?:e|ion|ing) (?:with|across)\b/i],
  ["Working with engineering and data", /(?:partner|collaborat|work)\w*(?: closely)? (?:with|across)[^.\n]{0,60}(?:engineer|data scien|product manag)/i],
  ["Design practice", /design practice|design craft|design leadership/i],
];
export const TAILOR_PATTERNS = [...SKILL_PATTERNS, ...EXTRA_PATTERNS];
export const tailorSkillsIn = (text) => TAILOR_PATTERNS.filter(([, re]) => re.test(text)).map(([n]) => n);

// A must-have skill the user typed. One of SKILL_PATTERNS (in any case) is read from the posting's signals as before; any other
// is matched as a whole word or phrase, case-insensitive, every character literal ("C++", "Node.js"), never inside a longer
// word ("R" is not in "React"). The API's CustomSkills.java follows the same rule.
const BUILT_IN = new Map(SKILL_PATTERNS.map(([n]) => [n.toLowerCase(), n]));
export const builtInSkill = (name) => BUILT_IN.get(String(name ?? "").trim().toLowerCase()) ?? null;
const literal = (word) => word.replace(/[\\^$.*+?()[\]{}|/]/g, "\\$&");
export const customSkillRe = (name) => new RegExp(`(?<![\\p{L}\\p{N}_])${String(name).trim().split(/\s+/).map(literal).join("\\s+")}(?![\\p{L}\\p{N}_])`, "iu");
