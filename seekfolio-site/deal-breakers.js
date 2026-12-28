// The deal-breakers under "More rules" (S.moreRules): each one that is on hides postings entirely, in the Jobs list,
// Today's top matches and the "Popping up now" row. The server applies the same rules to /api/jobs/search
// (seekfolio-api, jobs/DealBreakers.java); change both together. tools/deal-breakers.test.mjs checks that the two
// agency lists are the same.

// Staffing and recruiting agencies, matched against a posting's company name as a whole name, ignoring case and extra
// spaces: "Hays" hides "HAYS" but not "Haystack". Add a name here and in DealBreakers.AGENCIES.
export const STAFFING_AGENCIES = [
  "Adecco", "Aerotek", "Apex Systems", "Beacon Hill", "Beacon Hill Staffing Group", "Collabera", "CyberCoders", "Hays",
  "Insight Global", "Jobot", "Kelly Services", "Kforce", "Manpower", "ManpowerGroup", "Motion Recruitment", "Randstad",
  "Robert Half", "TEKsystems", "Vaco",
];

export const DEAL_BREAKERS = ["onsite", "nosalary", "agency"];

const name = (s) => String(s ?? "").trim().replace(/\s+/g, " ").toLowerCase();
const AGENCIES = new Set(STAFFING_AGENCIES.map(name));

export const isAgency = (company) => AGENCIES.has(name(company));
// Any stated pay, a range or a single figure, in any currency.
export const hasPay = (j) => !!(j.pay || j.salary);
// Only a posting known to be on-site and nothing else: hybrid, remote and a posting that does not say are kept.
// The boards say "on-site" but never how many days, so this is "on-site only", not "5 days".
export const onsiteOnly = (j) => {
  const where = `${j.location ?? ""} ${j.workplace ?? ""}`.toLowerCase();
  return /on-?site/.test(where) && !/remote|hybrid/.test(where);
};

export const dealBreakersOn = (more) => DEAL_BREAKERS.filter((k) => more?.[k]).length;
export const dealBreakerLine = (n) => `${n} deal-breaker${n === 1 ? "" : "s"} on`;

// False when a deal-breaker that is on hides the posting.
export const passesDealBreakers = (j, more) =>
  !(more?.onsite && onsiteOnly(j)) && !(more?.nosalary && !hasPay(j)) && !(more?.agency && isAgency(j.company));
