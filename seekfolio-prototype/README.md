# SeekFolio prototype

Plain HTML, CSS and JavaScript (no build step). Built from the Figma file "SeekFolio UI".

Run it:

    python3 server.py
    # open http://localhost:5173

Files
- `tokens.css` — Figma variables (Primitives → Tokens, Spacing, Radius) and text styles as CSS custom properties.
- `styles.css` — one class per Figma component: `.btn`, `.tab`, `.chip`, `.skill`, `.mono`, `.match`, `.select`, `.evidence`, `.check`.
- `data.js` — fictional jobs, the Haven posting, sample resume, tailoring changes, applications.
- `app.js` — state (saved in localStorage), hash router, screens and actions.
- `assets/` — icons downloaded from Figma.

Screens and states (all from the Wireframes file, no Figma Make needed)
- Onboarding O1–O7: `#/welcome`, `#/onb/resume`, `/check`, `/rules`, `/finding` (auto-advances), `/ready`. Replay from Demo controls (grid button) or Profile → Settings.
- Today (F01) with "Did you apply?" prompts; Jobs (F02, F02b In progress, F02c H-1B: pick "Needs H-1B sponsorship"), empty states E1 (set salary floor to $200,000) and E2 (Saved tab with nothing saved).
- Job detail (F03/F03a/F03b) for Northstar Studio, with did-you-apply banner (X3/F07), closed-posting banner (X1: open Alder Studio), Mark applied confirm (S8), Resume preview sheet (F03c), Apply popup.
- Your way in sheet (F05) → Send from Gmail / LinkedIn copy-and-open (F06), with schedule, undo, and verified-email rules.
- Tailor resume (F04), Cover letter (F04b), Applied (F08), Application detail (F09), Profile: Fit rules, Resume and links (F10), Connected accounts (F11), Settings.

Product rules kept: Gmail is send-only and nothing is sent without a click; status comes from prompts and manual updates; only verified emails are shown (with source); nothing untrue is added to a resume, letter or message; SeekFolio never submits applications.
Resumes and cover letters download as PDF (opens the print dialog; choose Save as PDF) or Word.

Live jobs
- Jobs loads real postings from public Greenhouse, Ashby and Lever company boards (list in `live.js`, `BOARDS`). Needs internet; no key. Nothing about you is sent.
- Fit rules show "not stated" when a posting doesn't say. Skills are found by keyword. Hiring contacts come only from Hunter (below). Today lists the top live matches, with a looping "Popping up now" row of job bubbles (`bubbles.js`; pause button, respects reduced motion). Tailoring and cover letters work on live postings: suggestions only reword resume lines or reorder skills (prepared logic, no AI service).
- Company logos (`logos.js`): original shapes for the fictional companies; live companies load their public icon from Google's favicon service, with initials as fallback.

Hunter (verified emails on live jobs)
- Create a file named `.env` in the folder ABOVE this one (`SeekFolio/.env`) with one line: `HUNTER_API_KEY=your_key`. Never commit or share it.
- Run `python3 server.py`. The key stays on your computer; the browser never sees it.
- Open a live job and press "Find verified emails". Only addresses Hunter marks valid are shown, with confidence and source. Results are not saved in the browser.
- These are real people's work emails: don't publish them or include them in portfolio screenshots.
- Apply on company site: sample jobs open `company.html`, a stand-in careers page that sends nothing; live jobs open the real posting.
- LinkedIn import: a job’s "Your way in" panel or Profile → Connected accounts reads a `Connections.csv` in the browser (sample in `../data-raw/linkedin-sample/`). Companies are matched by exact name.
- Live job pages show made-up contacts (no emails) so the referral flow can be demoed. They are not labelled on screen; only the Demo controls panel (bottom left) says people are sample data. Say so in any case study, video or user test. Your own `Connections.csv` replaces them.
- The assistant (bottom right, `assistant.js`) is a prototype with fixed rules over the app's own data; no AI service is called. The bubbles show jobs for your selected titles posted in the last 24 hours, or the last 7 days when there are none (in the 24-hour view, only where the board gives a time, so not Salesforce or Expedia). Dropdowns are custom, in the app's style.
- Salesforce and Expedia come from their Workday career sites through `server.py` (first 40 "product designer", 20 "software engineer" and 20 "manager" search results per company, cached for an hour). Software Engineer and Manager roles come from these two sites only. Job titles in the fit rules filter the list; with none selected, every loaded job shows. It isn't a documented API; check their terms before publishing.

Scrolling: on wider screens the header hides as you scroll down and returns when you scroll up (`scroll.js`). A back-to-top button appears after about 400px.
- Onboarding no longer asks for LinkedIn. After replaying it, connections show as not added until you add them from a job’s people panel. Reset demo data brings back the filled-in sample.
