// Small pure helpers for fields the API adds to a job: country (ISO code) and logoDomain.
// No DOM access, so tools/country-filter.test.mjs can load this file directly.

let names;
const regionNames = () => (names ||= new Intl.DisplayNames(["en"], { type: "region" }));

// "DE" -> "Germany". A code the runtime does not know is shown as it came.
export function countryName(code) {
  const c = String(code || "").trim().toUpperCase();
  if (!c) return "";
  try { const n = regionNames().of(c); return !n || n === "Unknown Region" ? c : n; } catch { return c; }
}

// Every country a job is in: the API's `countries`, or just its one `country` from an API that sends only that.
const jobCountries = (job) => {
  const list = Array.isArray(job.countries) ? job.countries : [job.country];
  return list.map((c) => String(c || "").trim().toUpperCase()).filter(Boolean);
};

// One option per distinct country among the loaded jobs, sorted by English name.
// Jobs with no country add no option.
export function countryOptions(jobs) {
  const codes = [...new Set(jobs.flatMap(jobCountries))];
  return codes.map((code) => ({ code, name: countryName(code) })).sort((a, b) => a.name.localeCompare(b.name, "en"));
}

// With a country chosen, a job shows only if it is in that country. A job with no known country
// is hidden then (it still shows under "All countries"): choosing India should not list Chicago.
export function countryOk(job, country) {
  const want = String(country || "").trim().toUpperCase();
  return !want || jobCountries(job).includes(want);
}

// Type-to-filter for the Country dropdown: case-insensitive match on the name, or the exact code.
export function filterCountries(options, query) {
  const q = String(query || "").trim().toLowerCase();
  return q ? options.filter((o) => o.name.toLowerCase().includes(q) || (o.code && o.code.toLowerCase() === q)) : options;
}

// A logo domain from the API goes into an image URL, so only a plain hostname is accepted
// (letters, digits and hyphens in dot-separated labels; no scheme, port, path, query or spaces).
const HOST = /^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$/i;
export const plainHostname = (d) => (typeof d === "string" && HOST.test(d.trim()) ? d.trim().toLowerCase() : "");
