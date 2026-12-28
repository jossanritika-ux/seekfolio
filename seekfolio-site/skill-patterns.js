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
