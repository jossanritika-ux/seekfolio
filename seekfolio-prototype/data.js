// Sample data. All jobs, people and the resume are fictional.
export const TITLES = ["Product Designer", "UX Designer", "UX/UI Designer", "Design Consultant", "Software Engineer", "Manager"];
export const SKILLS = ["Figma", "Design systems", "Prototyping", "Accessibility (WCAG)", "Usability testing"];
export const LEVELS = ["Entry", "Mid", "Senior", "Staff"];
export const EXPERIENCE = ["1 year", "3 years", "5 years", "8 years"];
export const LOCATIONS = ["Remote only", "Remote or hybrid", "Seattle / Hybrid", "On-site"];
export const SALARY = ["$120,000", "$150,000", "$180,000", "$200,000"];
export const AUTH = ["I don’t need sponsorship", "Needs H-1B sponsorship"];

export const JOBS = [
  { id: "tidepool", mono: "TL", title: "Senior Product Designer", company: "Tidepool Labs", meta: "Full-time · 5+ yrs · Remote, US · $160k–$190k · Posted today", rules: "All 5 rules fit", match: ["strong", "Strong match · Skills 9 of 12"], way: "you know 2 people", status: "new", sponsor: "says" },
  { id: "kestrel", mono: "KW", title: "Product Designer", company: "Kestrel Works", meta: "Full-time · 4–6 yrs · Seattle / Hybrid · $155k–$185k · Posted today", rules: "All 5 rules fit", match: ["strong", "Strong match · Skills 11 of 12"], way: "search alumni and ex-colleagues on LinkedIn", status: "new", sponsor: "past" },
  { id: "common", mono: "CG", title: "Product Designer", company: "Common Ground", meta: "Full-time · 3–5 yrs · Remote, US · $150k–$175k · Posted 1 day ago", rules: "4 of 5 rules", miss: "Figma not stated", match: ["partial", "Partial match · Skills 8 of 12"], way: "hiring team found", status: "new", sponsor: "unknown" },
  { id: "alder", mono: "AS", title: "Product Designer", company: "Alder Studio", meta: "Full-time · 3–5 yrs · Remote, US · $150k–$170k · Posted 2 days ago", rules: "All 5 rules fit", match: ["partial", "Partial match · Skills 6 of 12"], way: "search alumni and ex-colleagues on LinkedIn", status: "new", sponsor: "no", closed: true },
  { id: "lantern", mono: "LN", title: "Product Designer", company: "Lantern Health", meta: "Full-time · 3–5 yrs · Remote, US · $150k–$180k · Posted 3 days ago", rules: "All 5 rules fit", match: ["strong", "Strong match · Skills 10 of 12"], way: "hiring team found", status: "saved" },
  { id: "northwind", mono: "NW", title: "Senior UX Designer", company: "Northwind", meta: "Full-time · 5+ yrs · Remote, US · $165k–$190k · Posted 4 days ago", rules: "All 5 rules fit", match: ["partial", "Partial match · Skills 7 of 12"], way: "you know 1 person", status: "saved" },
  { id: "haven", mono: "H", title: "Product Designer", company: "Haven", meta: "Full-time · 3–5 yrs · Seattle / Hybrid · $150k–$180k · Posted 4 days ago", rules: "5 of 6 rules", miss: "Sponsorship not confirmed", match: ["strong", "Strong match · Skills 9 of 12"], way: "no contacts found yet at Haven", status: "saved", blurb: "work on making complex logistics feel simple" },
  { id: "northstar", mono: "NS", title: "Senior Product Designer", company: "Northstar Studio", meta: "Full-time · 3–5 yrs · New York / Hybrid · $145k–$170k · Posted 4 days ago", rules: "4 of 5 rules", miss: "Salary below your floor", match: ["strong", "Strong match · Skills 7 of 12"], way: "you know Sam Ortiz · 5 on the hiring team", status: "progress", skills: "7 of 12", people: true, blurb: "focus on accessible tools for independent makers" },
];

// Haven posting. kind: s = strong (✓), r = in other words (~), m = missing (⊘)
const MK = { s: "✓", r: "~", m: "⊘" };
export { MK };
export const POSTING = [
  { h: "About the team", p: ["At Haven, we’re making complex logistics feel simple. Join our product team to turn complex workflows into clear, useful experiences."] },
  { h: "What you’ll do", p: [["Use ", ["Interaction design", "s"], " and ", ["Prototyping", "s"], " to explore complex workflows. Build ", ["Design systems", "r"], " that bring consistency to the product. Partner with engineering on ", ["Accessibility (WCAG)", "r"], " so more people can use what we ship."]] },
  { h: "Required · technical", p: [["3–5 years of experience in a Senior role. Bring hands-on experience in ", ["Interaction design", "s"], ", ", ["Prototyping", "s"], ", ", ["Usability testing", "s"], ", ", ["Figma", "s"], ", ", ["Design systems", "r"], ", ", ["Accessibility (WCAG)", "r"], ". ", ["Figma", "s"], " is a must-have."]] },
  { h: "Required · non-technical", p: [["We look for ", ["Cross-functional collaboration", "s"], ", ", ["Communicating design decisions", "s"], ", ", ["Customer research", "m"], ". Work closely with product and engineering, explain your thinking, and bring customer needs into product decisions."]] },
  { h: "Preferred · nice to have", p: [["Experience with ", ["B2B SaaS", "s"], ", ", ["A/B testing", "m"], ", ", ["SQL basics", "m"], " is welcome, not a requirement. You don’t need every preferred skill to apply."]] },
  { h: "Pay & working here", p: ["$150,000–$180,000 USD base salary, plus equity, health coverage, and flexible time off. Hybrid in Seattle, with two days a week in the office."] },
  { h: "How we hire", p: ["Our interview process includes a portfolio conversation, a collaborative critique, and time with your future team. No unpaid take-home work."] },
];

export const FIT = {
  groups: [
    ["Required · technical", "4 of 6", [["Interaction design", "s"], ["Prototyping", "s"], ["Usability testing", "s"], ["Figma", "s"], ["Design systems", "r"], ["Accessibility (WCAG)", "r"]]],
    ["Required · non-technical", "2 of 3", [["Cross-functional collaboration", "s"], ["Communicating design decisions", "s"], ["Customer research", "m"]]],
    ["Preferred · nice to have", "1 of 3", [["B2B SaaS", "s"], ["A/B testing", "m"], ["SQL basics", "m"]]],
  ],
};

export const RESUME_LINES = [
  "Product Designer · 5 years", "ritika.jossan@example.com · Seattle, WA", "Portfolio: ritikajossan.design", "Experience",
  "Interaction design for complex product workflows.", "Prototyping in Figma to explore product ideas.", "Usability testing to inform product decisions.",
  "Maintained a shared component library for product teams.", "Collaborated with engineers on accessible product interfaces.",
  "Cross-functional collaboration: partnered with engineering to design accessible interfaces.", "Communicating design decisions to product and engineering teams.",
  "Contributed to product discovery.", "Designed workflows for B2B SaaS products.", "Designed and tested product prototypes.",
  "Partnered with data analysts to understand product usage.", "Skills", "Figma · Prototyping · Interaction design · Usability testing · B2B SaaS",
];

export const CHANGES = [
  { id: "c1", skill: "Design systems", line: 7, after: "Design systems: maintained a shared component library for product teams.", note: "Uses the posting’s words for experience already in your resume.", required: true },
  { id: "c2", skill: "Accessibility (WCAG)", line: 8, after: "Applied Web Content Accessibility Guidelines (WCAG) to product interfaces with engineers.", note: "Uses the posting’s words for experience already in your resume.", required: true },
  { id: "c3", skill: "SQL basics", line: 14, after: "Used SQL basics with data analysts to understand product usage.", note: "You confirmed this skill. The line uses your own words.", requires: "SQL basics" },
];
export const TAILOR_SKILLS = [["Customer research", "Required"], ["A/B testing", "Preferred"], ["SQL basics", "Preferred"]];

export const COVER = {
  intro: "I’m excited to apply for the Product Designer role at Haven. Haven’s work on making complex logistics feel simple is the kind of work I want to do next.",
  body: "With five years as a product designer, I have collaborated with engineers on accessible product interfaces. I have maintained a shared component library for product teams.",
  links: "You can see my work at ritikajossan.design.",
  close: "Thank you for reading. I’d love to talk about how I can help.",
};

export const SEED_APPS = [
  { id: "lumen", mono: "LH", title: "Product Designer II", company: "Lumen Health", day: 7, status: "Waiting", resume: "Tailored · 2 changes", timeline: [["Nov 27", "Applied · tailored resume"], ["Nov 28", "LinkedIn message sent to Dana Cole, Recruiter"]], messages: [["Nov 28", "To Dana Cole · Recruiter", "Hi Dana, I applied for the Product Designer II role at Lumen Health and would love to hear about the team’s priorities. Thanks, Ritika."]] },
  { id: "fernway", mono: "F", title: "Senior Product Designer", company: "Fernway", day: 10, status: "Waiting", resume: "Tailored · 4 changes", timeline: [["Nov 24", "Applied · tailored resume"], ["Nov 28", "Emailed their recruiter"]], messages: [] },
  { id: "juniper", mono: "JB", title: "Senior Product Designer", company: "Juniper Bank", day: 2, status: "Waiting", resume: "Original", timeline: [["Dec 4", "Applied · original resume"]], messages: [] },
  { id: "marlow", mono: "M", title: "Product Designer", company: "Marlow", day: 1, status: "Waiting", resume: "Original", timeline: [["Dec 5", "Applied · original resume"]], messages: [] },
  { id: "orbit", mono: "OL", title: "Senior Product Designer", company: "Orbit Labs", day: 12, status: "Interview", resume: "Original", timeline: [["Nov 22", "Applied · original resume"], ["Dec 2", "Interview scheduled"]], messages: [] },
  { id: "pinewood", mono: "P", title: "Product Designer", company: "Pinewood", day: 24, status: "No reply", resume: "Original", timeline: [["Nov 10", "Applied · original resume"]], messages: [] },
];
export const STATUSES = ["Waiting", "Replied", "Interview", "Rejected", "No reply"];

export const DETAIL = {
  northstar: [
    { h: "Build something that makes work feel better.", p: ["Northstar Studio makes accessible tools for independent makers. We’re looking for a product designer who turns messy problems into clear experiences."] },
    { h: "What you’ll do", p: [["• Lead ", ["interaction design", "s"], " and ", ["prototyping", "s"], " from discovery to launch"], ["• Grow our ", ["design systems", "r"], " with engineering through ", ["cross-functional collaboration", "s"]], ["• Run ", ["usability testing", "s"], " and ", ["customer research", "m"], " with real users"], ["• Make every flow meet ", ["Accessibility (WCAG)", "r"], " 2.2 AA"]] },
    { h: "What you’ll bring", p: [["• 3+ years designing ", ["B2B SaaS", "s"], " products in ", ["Figma", "s"]], ["• Clear ", ["communicating design decisions", "s"], " to partners and leaders"], ["• Nice to have: ", ["A/B testing", "m"], ", ", ["SQL basics", "m"]]] },
  ],
};

// People for the "Your way in" sheet (fictional). from: where they sit; kind: know | hiring
export const PEOPLE = {
  northstar: {
    know: [{ id: "sam", ini: "SO", name: "Sam Ortiz", title: "Senior Product Designer", where: "New York", degree: "1ST", note: "You worked together at Outline Systems, 2021–2022" }],
    team: [
      { id: "priya", ini: "PS", name: "Priya Shah", tag: "HIRING MANAGER", title: "Design Lead", where: "New York", note: "Same office as this role", email: "priya@northstarstudio.com", hunter: 94 },
      { id: "alex", ini: "AR", name: "Alex Rivera", tag: "TEAM", title: "Staff Product Designer", where: "New York", note: "Same office as this role" },
      { id: "mina", ini: "MK", name: "Mina Kaur", tag: "TEAM", title: "Product Manager", where: "New York", note: "Same office · 2nd connection via Sam Ortiz", email: "mina@northstarstudio.com", hunter: 91 },
      { id: "jordan", ini: "JL", name: "Jordan Lee", tag: "RECRUITER", title: "Recruiter", where: "Remote US", note: "Outside New York" },
      { id: "dev", ini: "DT", name: "Dev Thomas", tag: "TEAM", title: "Product Designer", where: "San Francisco", note: "Outside New York" },
    ],
  },
};

export const SKILLS_FOUND = ["Figma", "Interaction design", "Prototyping", "Usability testing", "Wireframing", "Component library", "Accessibility", "Cross-functional collaboration", "Stakeholder communication", "B2B SaaS"];

export const FIT_NS = {
  total: "7 of 12",
  groups: [
    ["Required · technical", "4 of 6", [["Interaction design", "s"], ["Prototyping", "s"], ["Figma", "s"], ["B2B SaaS", "s"], ["Design systems", "r"], ["Accessibility (WCAG)", "r"]]],
    ["Required · non-technical", "2 of 3", [["Cross-functional collaboration", "s"], ["Communicating design decisions", "s"], ["Customer research", "m"]]],
    ["Preferred · nice to have", "1 of 3", [["Usability testing", "s"], ["A/B testing", "m"], ["SQL basics", "m"]]],
  ],
};
