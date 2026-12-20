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

// Every place a job is in, as {country, region, city} (trimmed, country upper-cased, "" when not stated).
// The API's `places`; an API without it gives country-only places built from `countries`/`country`.
const jobPlaces = (job) => {
  const t = (v) => String(v || "").trim();
  if (Array.isArray(job.places)) return job.places.map((p) => ({ country: t(p?.country).toUpperCase(), region: t(p?.region), city: t(p?.city) })).filter((p) => p.country);
  return jobCountries(job).map((country) => ({ country, region: "", city: "" }));
};

const nameOptions = (names) => [...new Set(names)].map((name) => ({ code: name, name })).sort((a, b) => a.name.localeCompare(b.name, "en"));

// State/region options: the distinct regions of places in the chosen country. None until a country is chosen.
export function regionOptions(jobs, country) {
  const want = String(country || "").trim().toUpperCase();
  return want ? nameOptions(jobs.flatMap(jobPlaces).filter((p) => p.country === want && p.region).map((p) => p.region)) : [];
}

// City options: the distinct cities in the chosen state, or in the whole country when no state is chosen.
export function cityOptions(jobs, country, region) {
  const want = String(country || "").trim().toUpperCase(), reg = String(region || "").trim().toLowerCase();
  if (!want) return [];
  return nameOptions(jobs.flatMap(jobPlaces).filter((p) => p.country === want && p.city && (!reg || p.region.toLowerCase() === reg)).map((p) => p.city));
}

// The Country > State > City filter, strict like Country alone: a job passes only if one of its places
// has the chosen country (and region, and city). A job with no places is hidden once any of them is chosen.
// A state or city counts only with a country chosen.
export function placeOk(job, { country, region, city } = {}) {
  if (!countryOk(job, country)) return false;
  const want = String(country || "").trim().toUpperCase(), reg = String(region || "").trim().toLowerCase(), cit = String(city || "").trim().toLowerCase();
  if (!want || (!reg && !cit)) return true;
  return jobPlaces(job).some((p) => p.country === want && (!reg || p.region.toLowerCase() === reg) && (!cit || p.city.toLowerCase() === cit));
}

// Type-to-filter for the Country, State and City dropdowns: case-insensitive match on the name, or the exact code.
export function filterCountries(options, query) {
  const q = String(query || "").trim().toLowerCase();
  return q ? options.filter((o) => o.name.toLowerCase().includes(q) || (o.code && o.code.toLowerCase() === q)) : options;
}

// A logo domain from the API goes into an image URL, so only a plain hostname is accepted
// (letters, digits and hyphens in dot-separated labels; no scheme, port, path, query or spaces).
const HOST = /^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$/i;
export const plainHostname = (d) => (typeof d === "string" && HOST.test(d.trim()) ? d.trim().toLowerCase() : "");
