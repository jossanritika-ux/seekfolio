// The Today page's "Popping up now" row: the last 24 hours for your titles and place, then wider steps over the last
// 7 days, stopping at the first that has postings. The heading says which step it is, and a note says what was dropped.
// The API runs the same steps (seekfolio-api, jobs/JobTodayController.java, POST /api/jobs/today) and answers with the
// step's key; these steps run here only against an API without that endpoint. Change both together:
// seekfolio-site/tests/today-ladder.test.mjs and JobTodayControllerTest run the same cases on both.
// No DOM access, so the node tests load this file directly.
import { age, countryName, matchesTitle, placeOk } from "./job-fields.js";
import { passesDealBreakers } from "./deal-breakers.js";

const WEEK = 168;

// `place`: "full" is your country, state and city; "country" drops the state and city; "any" is anywhere.
// `titles: false` drops your job titles. `when`: the step is tried only if your place has that much in it.
export const LADDER = [
  { key: "24h", hours: 24, titles: true, place: "full" },
  { key: "7d", hours: WEEK, titles: true, place: "full" },
  { key: "7d-country", hours: WEEK, titles: true, place: "country", when: "within" },
  { key: "7d-anywhere", hours: WEEK, titles: true, place: "any", when: "country" },
  { key: "7d-all-titles", hours: WEEK, titles: false, place: "full" },
  { key: "7d-all-titles-anywhere", hours: WEEK, titles: false, place: "any" },
];

const placeOf = (S) => ({ country: String(S.country || "").trim(), within: [S.city, S.region].filter((v) => String(v || "").trim()).join(", ") });

// Posted within the last `hours`, newest first. Hidden jobs, and jobs a deal-breaker hides, never show: the steps
// widen the titles and the place, never the deal-breakers.
// A date with no time only counts in windows of days, and not when it's dated today (no hour to show).
export function recentIn(jobs, S, hours, { place = "full", titles = true } = {}, now = Date.now()) {
  const where = place === "any" ? () => true : place === "country" ? (j) => placeOk(j, { country: S.country }) : (j) => placeOk(j, S);
  return jobs.filter((j) => {
    const dateOnly = /^\d{4}-\d{2}-\d{2}$/.test(String(j.posted));
    if (dateOnly && (hours <= 24 || age(j.posted, now) === "Today")) return false;
    return now - new Date(j.posted) <= hours * 36e5 && (!titles || matchesTitle(j.title, S.titles)) && where(j) && S.jobState?.[j.id] !== "hidden" && passesDealBreakers(j, S.moreRules);
  }).sort((a, b) => new Date(b.posted) - new Date(a.posted));
}

// The first step that applies and has postings, as { step, items }. `recent(hours, { place, titles })` lists them.
export function ladder(recent, S) {
  const { country, within } = placeOf(S);
  for (const s of LADDER) {
    if ((s.when === "within" && !(country && within)) || (s.when === "country" && !country)) continue;
    const items = recent(s.hours, { place: s.place, titles: s.titles });
    if (items.length) return { step: s.key, items };
  }
  return { step: "7d", items: [] };
}

const theCountry = (c) => { const n = countryName(c); return /^(United |Netherlands$|Philippines$|Bahamas$|Czech Republic$|Dominican Republic$|Gambia$|Maldives$)/.test(n) ? `the ${n}` : n; };

// The heading's span and the note for a step, worded from your place.
export function ladderText(step, S) {
  const { country, within } = placeOf(S);
  switch (step) {
    case "24h": return { span: "last 24 hours" };
    case "7d-country": return { span: `last 7 days · ${countryName(country)}`, note: `None in ${within} yet, so showing ${theCountry(country)}.` };
    case "7d-anywhere": return { span: "last 7 days · all locations", note: `None in ${within ? `${within} or ` : ""}${theCountry(country)} yet, so showing all locations.` };
    case "7d-all-titles":
    case "7d-all-titles-anywhere": return { span: "last 7 days · all new jobs", note: "Nothing new for your job titles, so showing all new postings." };
    default: return { span: "last 7 days" };
  }
}
