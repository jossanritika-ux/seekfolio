// Company logos for the monogram box. Initials stay underneath as the fallback.
// Sample companies are fictional, so their marks are simple original shapes drawn here.
// Live companies use the site's public icon from Google's favicon service (only the company domain is requested).
import { plainHostname } from "./job-fields.js";

const MARKS = {
  "Tidepool Labs": ["#0E7C86", '<path d="M8 20q6-8 12 0t12 0M8 28q6-8 12 0t12 0" fill="none" stroke="#fff" stroke-width="3.5" stroke-linecap="round"/>'],
  "Kestrel Works": ["#B4532A", '<path d="M7 15l13 6 13-6-9 13-4-4-4 4z" fill="#fff"/>'],
  "Common Ground": ["#2F6B3B", '<circle cx="16" cy="20" r="8" fill="none" stroke="#fff" stroke-width="3"/><circle cx="24" cy="20" r="8" fill="none" stroke="#fff" stroke-width="3"/>'],
  "Alder Studio": ["#5B4636", '<path d="M20 8c9 7 9 17 0 24-9-7-9-17 0-24z" fill="#fff"/><path d="M20 14v18" stroke="#5B4636" stroke-width="2"/>'],
  "Lantern Health": ["#C47F20", '<rect x="13" y="13" width="14" height="17" rx="5" fill="#fff"/><path d="M16 9h8M16 33h8" stroke="#fff" stroke-width="3" stroke-linecap="round"/>'],
  Northwind: ["#1F4E8C", '<path d="M8 15h17a4 4 0 10-4-4M8 21h23a4 4 0 11-4 4M8 27h11" fill="none" stroke="#fff" stroke-width="3" stroke-linecap="round"/>'],
  Haven: ["#7A3E8E", '<path d="M8 20L20 10l12 10v12H8z" fill="#fff"/><rect x="17" y="23" width="6" height="9" fill="#7A3E8E"/>'],
  "Northstar Studio": ["#191919", '<path d="M20 6l3.5 10.5L34 20l-10.5 3.5L20 34l-3.5-10.5L6 20l10.5-3.5z" fill="#fff"/>'],
  "Lumen Health": ["#1F7A4D", '<path d="M17 9h6v8h8v6h-8v8h-6v-8H9v-6h8z" fill="#fff"/>'],
  Fernway: ["#3D7A2C", '<path d="M20 33V9M20 15l-8-4M20 15l8-4M20 22l-10-4M20 22l10-4M20 29l-8-3M20 29l8-3" stroke="#fff" stroke-width="3" stroke-linecap="round" fill="none"/>'],
  "Juniper Bank": ["#32407B", '<path d="M8 16l12-8 12 8zM12 19v10M20 19v10M28 19v10M8 32h24" fill="#fff" stroke="#fff" stroke-width="3"/>'],
  Marlow: ["#A3303E", '<path d="M9 30V11l11 12 11-12v19" fill="none" stroke="#fff" stroke-width="4" stroke-linejoin="round" stroke-linecap="round"/>'],
  "Orbit Labs": ["#2B2D6E", '<circle cx="20" cy="20" r="6" fill="#fff"/><ellipse cx="20" cy="20" rx="14" ry="6" fill="none" stroke="#fff" stroke-width="2.5" transform="rotate(-30 20 20)"/>'],
  Pinewood: ["#24523F", '<path d="M20 7l9 12h-5l8 11H8l8-11h-5z" fill="#fff"/><path d="M20 30v5" stroke="#fff" stroke-width="3"/>'],
};
const DOMAINS = { Figma: "figma.com", Airbnb: "airbnb.com", Duolingo: "duolingo.com", Asana: "asana.com", Pinterest: "pinterest.com", Reddit: "reddit.com", Linear: "linear.app", Ramp: "ramp.com", Notion: "notion.so", Spotify: "spotify.com", Salesforce: "salesforce.com", Stripe: "stripe.com", Databricks: "databricks.com", Cloudflare: "cloudflare.com", Discord: "discord.com", Instacart: "instacart.com", Lyft: "lyft.com", Dropbox: "dropbox.com", GitLab: "gitlab.com", Coinbase: "coinbase.com", Anthropic: "anthropic.com", Datadog: "datadoghq.com", MongoDB: "mongodb.com", Expedia: "expedia.com" };

// `domain` is the API's logoDomain for the job (optional); the DOMAINS table is the fallback.
export function logoImg(company, domain) {
  const m = MARKS[company], d = plainHostname(domain) || DOMAINS[company];
  if (m) return `<img src="data:image/svg+xml,${encodeURIComponent(`<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 40 40"><rect width="40" height="40" fill="${m[0]}"/>${m[1]}</svg>`)}" alt="">`;
  if (d) return `<img class="remote" src="https://www.google.com/s2/favicons?domain=${d}&sz=128" alt="" referrerpolicy="no-referrer">`;
  return "";
}

// Remove broken remote icons (replaces the inline onerror handler so the page needs no inline scripts).
document.addEventListener("error", (e) => { if (e.target && e.target.tagName === "IMG" && e.target.classList.contains("remote")) e.target.remove(); }, true);
