This assessment is kept for the day Quebec is served; it is not needed while Quebec is excluded.

# Quebec: assessment of personal data leaving Quebec (first draft)

Private note for the owner. It is a factual first draft of what would have to be assessed if SeekFolio served
residents of Quebec, who are excluded at present (Terms, section 2). It is not legal advice and it decides
nothing.

## 1. What leaves Quebec

Everything SeekFolio holds about a user would leave Quebec and Canada: the application and database run in
Oregon, United States, and email delivery goes to a company in France.

| Data category | Where it ends up |
| --- | --- |
| Email address, Google identifier | Neon database (Oregon); Brevo (email address, for delivery); Google (only if the user signs in with Google) |
| Profile details and resume text (text lines only, never the file) | Neon database (Oregon), encrypted by the application first |
| Fit rules, saved jobs, applications, saved searches, alert settings | Neon database (Oregon), not encrypted by the application |
| Consent records | Neon database (Oregon) |
| Sign-in security data (IP address and user agent of sign-in requests, session times) | Neon database (Oregon) |
| Sign-in and alert emails (address, message; alert emails list job titles, companies and links) | Brevo (France) |
| Technical logs (address, time, path, status) | Render (Oregon), Cloudflare (United States and its global network) |
| Page views (no cookie, no identifier) | Cloudflare |
| Analytics replay (clicks, scrolling, region, browser; inputs masked) | Microsoft Clarity, only if the user allows it and the browser does not send Global Privacy Control |
| Font and logo requests (IP address, page viewed) | Google |

## 2. Recipients and locations

From [subprocessors](legal/subprocessors.md): Cloudflare (United States and its global network), Render
(Oregon, United States), Neon (Oregon, United States), Brevo (a company based in France; its data-centre
locations have not been verified), Google (United States and other locations), Microsoft (United States and other
locations), Porkbun (domain and DNS only, no user data).

## 3. Safeguards actually built

- HTTPS in transit.
- Profile and resume text encrypted by the application (AES-256-GCM, a random IV per write, bound to the user and
  the kind of document) before they are stored; key held in the Render environment, never in the database.
- Sign-in and session secrets stored only as hashes.
- Separate consent for the Terms and for storing the resume, recorded with date and policy version, withdrawable
  in Settings; analytics off until the user allows it and refused automatically on Global Privacy Control.
- Download of all data and account deletion (erased after 7 days).
- Separate database roles for the application and the crawler.
- No sale or sharing of data, and no advertising trackers.

## 4. Residual risks

- Data in the United States is open to lawful access by United States authorities; nothing in the application
  prevents that.
- Only the profile and the resume are encrypted by the application. The rest of the database is readable by
  anyone who can read the database. Whether Neon encrypts storage at rest has not been confirmed from anything in
  this repository.
- One key protects all encrypted documents and is held by one person; losing it makes them unreadable, and a leak
  of the key together with a copy of the database exposes them.
- Brevo's data-centre locations and whether a data processing agreement with Brevo has been accepted in the Brevo
  account have not been confirmed.
- The services run on free tiers that can change or end.
- Technical log retention is not configured in the repository.

## 5. What the owner must decide and sign

1. Whether to serve Quebec at all. If yes, whether the transfers above, with these safeguards, are acceptable.
2. Whether a French-language notice and a named person responsible for protecting personal information are
   needed, and who that is.
3. How the risks in section 4 are to be handled: confirm Neon's encryption at rest, confirm Brevo's data centres
   and data processing agreement, decide the log retention.
4. Whether the privacy notice needs a Quebec section before sign-up is opened.

Name: ____________________  Date: ____________________  Decision: ____________________
