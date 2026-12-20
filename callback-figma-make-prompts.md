# Callback – Figma Make prompts

Built 2026-11-30 from the screens list (FigJam section 11), the IA (section 9) and the flows (section 10).
Research board: https://www.figma.com/board/1f6qcc9ti4nbpRfCZYtQcv

**How to use:** paste Prompt 0 first and check the design system page before moving on. Then paste Prompts 1–4 one at a time, in the same Make file. Don't merge them into one prompt.

---

## What I took from your references (and what I left out)

| Reference | Borrow | Leave out (this is where it starts looking like everyone else) |
|---|---|---|
| Job finder dashboard (JobTrack) | Job card layout: logo, title, one row of facts with icons (type, years, location), salary, then the action. Filter rail on the left. | The blue gradient "Find your dream job" banner, lorem text, "49 applied" counts (they pressure people and aren't in our research), red "Urgent" badges |
| AI communication platform (B-Sales) | A headline that counts what needs action ("3 conversations need a manager" → "2 jobs need a follow-up"). Two-tone headline, with the second line in gray. A "waiting" list that shows elapsed time. Black pill buttons. Pill tabs in the top nav. A person can take over from the AI at any time. | The violet hero card, stat tiles with % changes (job seekers aren't a sales team, so numbers going up and down would only add anxiety) |

**Why Callback won't look AI-generated:** most AI-made dashboards share the same defaults: Inter font, blue or purple gradients, ✨ sparkle icons for AI, soft drop shadows, a 4-stat row. Prompt 0 bans those and replaces each one with a choice tied to our research:
- **Warm paper and ink colors**, not tech blue. The job search is stressful, so it should feel calm and personal.
- **AI content looks like a draft**: a dashed border and a small mono "AI DRAFT" label. It only becomes solid once you accept it. This is the research principle "you approve every change" made visible, not just decoration.
- **Amber is used only for time.** Nudges, days since applying and "may be closed" are amber, so color has one job.
- **A serif for headlines**, and mono for dates, day counts and labels.

---

## Prompt 0 — Context + design system (paste first)

```
You are building a clickable prototype for "Callback", an AI-assisted job search workspace for tech job seekers (product designers and software engineers). Desktop web, 1440px wide. This is a portfolio case study, so it must look designed, not templated.

RESEARCH CONTEXT
Research board (FigJam, "Callback – Research Synthesis"): https://www.figma.com/board/1f6qcc9ti4nbpRfCZYtQcv
If you can't open the link, use this summary of it:
- Job seekers lose jobs to silence: they don't know when to follow up or whom to contact.
- They distrust AI resume tools that invent skills. Every AI change must be visible and approved by the user.
- They decide on fit with rules (level, years, location, salary floor, must-haves), not a "match score". Show a fit checklist, never a % score.
- Outreach works best days 0-3 after applying; follow-up around day 5-7. Max 2 nudges per job, then stop (no nagging).
- The user always sends messages themselves, from their own LinkedIn or email. Callback only drafts.
- Callback must remember which resume version and message went with each application.

STEP 1: Build the design system FIRST, before any screens.
Put all tokens in one theme file as CSS variables, and build every screen ONLY from these tokens and components. No hard-coded colors, sizes or one-off styles anywhere.

Color tokens
--paper: #F5F3EE (app background)
--surface: #FFFFFF (cards)
--surface-sunken: #EDEAE3 (inputs, wells, segmented control track)
--ink-900: #17181C (primary text, primary buttons)
--ink-600: #5C5F66 (secondary text)
--ink-400: #8E9198 (muted text, AI dashed borders)
--line: #E2DED6 (borders, dividers)
--brand: #1F5C4A (deep green: links, selected states, success, "fits" marks)
--brand-soft: #DCEBE4
--time: #B8700F (amber: ONLY for time-related things: nudges, days since applied, "may be closed")
--time-soft: #F8EBD3
--danger: #B4352A, --danger-soft: #F6DEDA (errors and flagged AI skills only)
--ai-surface: #F1EFE9 (background of AI drafts)

Type tokens
Display and page titles: "Instrument Serif", 40/44 and 28/34. Headlines can be two-tone: first line ink-900, second line ink-400 (example: "Good morning, Maya." / "2 jobs need a follow-up.")
UI text: "Instrument Sans". H2 20/28 semibold, H3 16/24 semibold, body 15/22, small 13/18.
Data and labels: "JetBrains Mono" 12/16, uppercase, letter-spacing 0.04em. Use for day counts ("DAY 6"), dates, tags and the "AI DRAFT" label.

Space: 4, 8, 12, 16, 24, 32, 48, 64. Radius: 6 inputs, 12 cards, 999 buttons and pills.
Elevation: none. Use 1px --line borders instead of shadows. Only modals and sheets get one soft shadow.

Components (build each with all of its states: default, hover, focus with a visible 2px --brand focus ring, disabled):
1. Button: primary (ink-900 pill, white text), secondary (outline), ghost, destructive. Sizes M and S.
2. Top nav: Callback wordmark (serif) on the left, pill tabs in the middle (Jobs, Applied, Profile), avatar on the right. Active tab = ink-900 pill.
3. Segmented control: "All | Saved".
4. Tag: neutral (level, years), time (amber, e.g. "MAY BE CLOSED"), brand.
5. Fit checklist: rows of the user's rules, each with a text mark: "✓ Fits" (brand), "✕ Doesn't fit" (danger), "? Not stated" (ink-400). Never only color: always the symbol plus the word.
6. Job card: company monogram (letters in a square, no real logos), title, company, a row of facts (Full-time · 3-5 yrs · Senior · Remote / Seattle), salary, a compact fit checklist summary ("4 of 5 rules fit"), tags, a save icon button. No applicant counts.
7. Status pill: Waiting, Interview, Rejected, No reply. Each has its own icon and text, not color alone.
8. Nudge card: amber left rule, mono "DAY 6" label, one sentence, 3 actions (Follow up / Snooze 3 days / Let it go).
9. AI draft block: --ai-surface background, 1.5px DASHED --ink-400 border, mono label "AI DRAFT · YOU APPROVE". When the user accepts, it becomes a solid white card with a solid border.
10. Change row (resume diff): before line (strikethrough, ink-400), after line (ink-900, changed words underlined in brand), a reason line in small text, and buttons Accept / Reject / Ask AI to edit.
11. Flagged change: same as the change row with a danger-soft background and the text "This adds a skill you didn't confirm. Keep it only if it's true." Reject is the default (preselected) action.
12. Skill check row: skill name + two choices "I have this" / "I don't".
13. Person row: initials avatar, name, role, LinkedIn link.
14. Timeline item: mono date, event text.
15. Side sheet (480px from the right), Modal, Toast, Banner (info, time, danger).
16. Empty state: small line illustration made of the brand shapes (no stock art, no people), one-sentence "why it's empty", ONE button.
17. Inputs: text, textarea, select, checkbox, toggle.

Create a "Design system" page in the prototype that shows every token (color swatches with names, type scale, spacing) and every component with its states. This page is part of the deliverable.

DO NOT USE: Inter or Roboto, blue or purple gradients, glassmorphism, sparkle ✨ or magic-wand icons for AI, emoji in UI, stock photos, 3D illustrations, drop shadows on cards, "% match" scores, lorem ipsum, generic "Welcome back" dashboards with 4 stat tiles. AI is shown only through the AI draft block style and the word "AI", never sparkles.

Content: realistic but fictional. User: Maya Chen, Product Designer, 5 years. Fictional companies (e.g. Fernway, Lumen Health, Tidepool Labs, Outline Systems). Real-sounding job titles and salaries in USD. Use plain, kind, human words.

For now, build ONLY the design system page and the empty app shell (top nav with the 3 tabs). Stop there.
```

---

## Prompt 1 — Jobs and Job detail (Flow 1, first half)

```
Using ONLY the Callback design system tokens and components you built, add these screens. Names must match exactly.

S4 "Jobs" (Jobs tab, the default screen):
- Two-tone serif headline: "Good morning, Maya." / "6 new jobs fit your rules."
- Left rail (280px): the fit rules as filters (level, years, location, salary floor, must-haves), with an "Edit fit rules" link.
- Main column: Segmented control "All | Saved", then a list of 8 job cards. One card has the time tag "MAY BE CLOSED". The save icon toggles and adds the job to Saved.
- Right column (320px): a "Needs you" list (like a waiting list): 2 applied jobs with mono "DAY 6" in amber and a "Follow up" button. This shows that Callback tracks what happens after you apply.

E1 empty state on Jobs (All): "No jobs match your rules right now. Salary floor is hiding the most (12 jobs)." Button: "Loosen salary floor". Secondary link: "Edit fit rules".
E2 empty state on Jobs (Saved): "Jobs you save show up here, so you can come back and apply." Button: "Browse jobs".
Add a small hidden toggle in the prototype (bottom-left, labeled "Demo: empty states") so I can show E1 and E2 in testing.

S5 "Job detail" (click a job card):
- Header: monogram, title, company, facts row, "Save" and "Open posting" buttons.
- Full fit checklist (each rule with ✓ / ✕ / ?).
- Posting text (realistic, fictional).
- Right side: an action column with three steps in order: 1 "Tailor resume" (primary button), 2 "Hiring team" (opens a side sheet, built in prompt 3), 3 "Mark applied".
X1 on the job with "MAY BE CLOSED": a time banner at the top: "This posting may be closed. Check the company site before you tailor." Buttons: "Open company site", "Hide job".
X3: on one job that has a downloaded resume but was never marked applied, show a banner: "Did you apply to this job?" Buttons: "Yes, mark applied" / "Not yet".
```

---

## Prompt 2 — Tailor resume and Mark applied (Flow 1, second half)

```
Using ONLY the Callback design system, add the Tailor resume flow, opened from "Tailor resume" on Job detail. Full screen with a "Back to job" link and a 2-step progress bar: "1 Skills check · 2 Review changes".

S6 "Tailor resume: skills check":
- Intro: "This job asks for 3 skills that aren't in your resume. Tell us which ones are true. We will never add a skill you don't have."
- 3 skill check rows (e.g. "Design systems in Figma variables", "Usability testing with 10+ users", "SQL basics"). Choosing "I don't" shows a small note under the row: "AI won't add this."
- Button: "Continue" (disabled until all 3 are answered).

S7 "Tailor resume: review changes":
- Left (60%): a list of 6 change rows (AI draft block style). Each has Accept / Reject / Ask AI to edit. Accepted rows turn solid. A counter at the top: "4 of 6 reviewed".
- One of them is X4, the flagged change: the AI adds "A/B testing", a skill that is not in the resume and that the user never confirmed. Show it with the danger-soft style, the warning text, and Reject preselected.
- Right (40%): a live preview of the resume page with the accepted changes highlighted in brand-soft.
- "Download resume" is disabled until all changes are reviewed. Tooltip: "Review every change first."

S8 "Mark applied" (side sheet, opened from Job detail after downloading):
- "Mark this job as applied?" "We'll save the resume you used (Fernway – Senior Product Designer – v1) and start counting days." Buttons: "Mark applied" / "Cancel".
- After confirming: a toast "Moved to Applied. Day 0 starts today." and the job leaves the Jobs list.
```

---

## Prompt 3 — Hiring team and outreach (Flow 2)

```
Using ONLY the Callback design system, add:

S9 "Hiring team" side sheet (opened from Job detail):
- E4 empty state first: "Who to look for: hiring manager, design lead, recruiter." Plus a button "Search on LinkedIn" (opens a new tab, just a link) and a secondary "Add a person".
- "Add a person" form: name, role, LinkedIn link. After saving, show a person row.
- X6: a link "No one found?" opens: "No luck? Try a recruiter or team lead, or skip outreach for this job." Buttons: "Show other roles" / "Skip outreach".

S10 "Draft outreach message" (from a person row, "Draft message"):
- AI draft block with a short, honest message. The common ground is real (both worked on accessibility, taken from Maya's resume). Above the draft, in small text: "Based on: your resume and the posting. We never invent common ground."
- Editable text area. A time banner: "DAY 1 · Days 0-3 after applying get the most replies."
- Buttons: "Copy message" (toast "Copied. Send it from your LinkedIn or email.") and then "Mark as sent".
- Closing without sending shows the toast "Draft saved on this job." (X7)
- After "Mark as sent": person row shows mono "SENT · NOV 30" and Job detail logs it.
```

---

## Prompt 4 — Applied and follow-up (Flow 3)

```
Using ONLY the Callback design system, add:

S11 "Applied" (Applied tab):
- Two-tone headline: "8 applications." / "2 need a follow-up."
- Grouped list by status pill (Waiting, Interview, Rejected, No reply). Each row: monogram, title, company, mono "DAY 6" (amber when a nudge is due), resume version used, status pill.

S12 "Application detail" (click a row):
- Header with status pill and a "Change status" select.
- Nudge card at the top (for a day-6 job): "No reply yet. This is a good time to follow up." Actions: Follow up / Snooze 3 days / Let it go.
- Timeline: Applied (Nov 24, resume v1), Message sent to Priya Shah, Design Lead (Nov 25), Nudge (Nov 30).
- Panels: "Resume used" (opens the saved version), "Messages sent".
- Snooze shows the toast "We'll remind you on Dec 3." Let it go sets the status to "No reply" and the toast "Moved to closed. No more nudges."

S13 "Follow-up draft": same layout as S10, written as a short, polite follow-up. Copy message, then Mark as sent. After sending: "Next check in 7 days."

Mark these with a small mono "TO TEST" tag in the demo toggle panel only (not in the main UI): snooze length 3 days, next check 7 days, max 2 nudges.

Final check: every screen uses only the design system tokens and components. If you created any new style, add it to the Design system page or replace it with an existing token.
```

---

## Prompt L — SeekFolio logo and brand (paste right after Prompt 0, or now if you already built screens)

```
The product is now called "SeekFolio" (not Callback). Replace the name everywhere in the UI.

1. Update brand tokens in the theme file (keep every other token as it is):
--brand: #4324F5 (links, selected states, primary accents)
--brand-mid: #8F7BFA
--brand-tint: #C9C0FD
--brand-soft: #ECE9FE (selected backgrounds, accepted-change highlight)
--success: #1F7A4D (only for "✓ Fits" marks and positive status)
Primary buttons stay ink-900. Do not add gradients.

2. Create a reusable Logo component with 3 variants: "light" (on paper/white), "reversed" (on --brand), "dark" (on ink). Props: variant, size ("nav" = 28px mark, "lg" = 72px mark), showWordmark (true/false).

The mark is this exact SVG (64x64 viewBox). Do not redraw or restyle it:
<svg viewBox="0 0 64 64" xmlns="http://www.w3.org/2000/svg">
  <rect x="18" y="4" width="38" height="48" rx="5" fill="BACK"/>
  <path d="M13 12H37L47 22V55a5 5 0 0 1-5 5H13a5 5 0 0 1-5-5V17a5 5 0 0 1 5-5Z" fill="SHEET"/>
  <path d="M37 12V19a3 3 0 0 0 3 3H47Z" fill="FOLD"/>
  <path d="M36 29C33 25.5 29.5 25 27 25C22 25 18.5 27.5 18.5 31C18.5 35 23 36.5 27 37.5C31 38.5 36 40 36 44C36 47.5 32 50 27 50C23.5 50 20 48.5 18 46" fill="none" stroke="S" stroke-width="5" stroke-linecap="round"/>
</svg>
Colors per variant (BACK / SHEET / FOLD / S):
light:    #C9C0FD / #4324F5 / #8F7BFA / #FFFFFF
reversed: #8F7BFA / #FFFFFF / #C9C0FD / #4324F5
dark:     #3A2FA0 / #6E55FF / #A897FF / #FFFFFF

Wordmark: the text "SeekFolio" in "Instrument Serif", regular weight, letter-spacing -0.01em, placed 10px right of the mark, vertically centered. "Seek" in brand color, "Folio" in ink:
light: Seek #4324F5, Folio #17181C
reversed: Seek #C9C0FD, Folio #FFFFFF
dark: Seek #A897FF, Folio #F5F3EE
Font size = mark size x 0.8.

3. Use the Logo (light, nav size) on the left of the top nav. Use it as the favicon (mark only). Add all 3 variants and the new brand swatches to the Design system page.
```

---

## Prompt F — Pre-test fixes (from the 2026-12-01 review)

```
Fix these before usability testing. Keep the design system exactly as it is.

BLOCKERS
1. "Mark as sent" in the Follow-up draft sheet (S13) does nothing. Make it work every time: it closes the sheet, adds "Follow-up sent to Priya Shah" to the timeline with today's date, replaces the nudge card with "Next check in 7 days", and shows the toast "Marked as sent." Do the same for "Mark as sent" in the outreach draft (S10).
2. "Copy message" shows "Select the message and copy it with your keyboard." In this prototype, always show the toast "Copied. Send it from your LinkedIn or email." even if the clipboard is blocked. "Mark as sent" must never depend on the copy working.
3. Hide all screen and state IDs from the UI (for example "S5 / JOB DETAIL", "S6 / TAILOR RESUME", "S12 / APPLICATION DETAIL", "S13 / LUMEN HEALTH", "X4 · UNCONFIRMED SKILL", "SEEKFOLIO / SHEET", "SEEKFOLIO / APP SHELL"). Show them only when "Show screen IDs" is turned on in Demo controls (off by default). Rename the X4 label to "Unconfirmed skill".
4. Remove the sentence "This prototype uses sample drafts, not a connected AI service. Nothing is sent to an employer." from the Tailor resume screen.
5. Add a "Reset demo" button to Demo controls that restores all starting data (jobs, saved, applied, sent messages, answers).
6. The Demo controls button overlaps page content (the Must-haves checkbox and Salary floor row). Make it a small pill in the bottom-RIGHT corner, above all content, with a 16px margin.

LEARNING QUALITY
7. Job cards: vary the fit. Make 3 of the 8 jobs NOT a full fit (e.g. "3 of 5 rules fit", "4 of 5 rules fit"), and on those cards show the first failing rule in text, e.g. "✕ Salary below your floor". Show a full fit as "✓ All 5 rules fit" in success green, and partial fit in ink-600 (not green). Mix titles (Product Designer, Senior Product Designer, Design Systems Designer, UX Engineer). Only 3 jobs get the NEW tag.
8. Remove the top filter bar dropdowns (roles, location, remote). Keep the search field and Sort. The left "Your fit rules" panel is the only filter, so there is one place that decides fit.
9. Review changes: only show lines that actually change. Lines kept because the user answered "I don't" go into one quiet note at the top: "2 lines kept as written, because you said you don't have these skills." The counter starts at "0 of 4 reviewed".
10. (Skip: replaced by Prompt G, which moves the skills check to Job detail.)
11. Change "Download a .txt copy" to "Download PDF" (it can download the same file; the label matters for testing).
12. Application detail: show status once. Remove the status pill next to the title and keep the "Change status" select, styled as the status pill.
13. Fernway shows as NEW in Jobs and as Interview in Applied. Remove Fernway from the Jobs list.
14. Profile tab: replace the empty state with 3 rows: "Fit rules", "My resume", "Settings", each with a one-line description and a chevron. They can open simple static pages.
```

---

## Prompt G — Skills match on Job detail, tailor only when it helps (paste after Prompt F)

```
Redesign how fit and skills work. Use only existing design system tokens and components. Never show a single % match score.

A. JOB DETAIL gets two clearly separate sections, in this order, above the posting:

1. "Does this job fit you?" (the user's rules about the JOB)
Header: "4 of 5 rules fit". Every rule row shows the job's value next to the user's rule, so the reason is visible, e.g.
  ✓ Level: Senior · you want Senior
  ✓ Experience: 3-5 yrs · you have 5
  ✓ Location: New York / Hybrid · you accept hybrid
  ✕ Salary: $145k-$170k · your floor is $150k (text: "Lower end is below your floor")
  ? Must-have Figma: not stated in the posting
Job cards in the list show the same header plus the first failing rule ("✕ Salary below your floor").

2. "Do you fit this job?" (the JOB's skills compared with My resume)
Header: "Skills match: 7 of 12" with a one-line explanation: "Counted from the skills this posting names, compared with your resume. Required skills matter most."
A breakdown with 3 rows, each with a thin segmented bar (filled segment = strong, outlined = partial, empty = missing) and a count:
  Required · technical   4 of 6
  Required · non-technical   2 of 3
  Preferred   1 of 3 (marked "nice to have")
Below, three groups of skill chips. Each chip opens a small popover with evidence:
  STRONG (brand-soft chip, ✓): in your resume with the posting's words. Popover shows the resume line it came from, e.g. Cross-functional collaboration → "Partnered with engineering to design accessible interfaces." Skills: Interaction design, Prototyping, Usability testing, Figma, Cross-functional collaboration, Communicating design decisions, B2B SaaS.
  IN OTHER WORDS (outlined chip, ~): you have it, but your resume words it differently, so keyword search may miss it. Popover: "Posting says 'design systems'. Your resume says 'shared component library'." Skills: Design systems, Accessibility (WCAG).
  MISSING (dashed chip): not in your resume. Each shows Required or Preferred and has inline buttons "I have this" / "I don't". "I don't" = "We won't add this." Skills: Customer research (Required), A/B testing (Preferred), SQL basics (Preferred).
(This replaces the separate skills-check screen. Remove that step from Tailor resume.)

3. A recommendation card directly under the skills section, which decides how prominent Tailor resume is:
  - If any REQUIRED skill is "in other words" or confirmed with "I have this" but missing: "Tailoring recommended. 2 required skills are in your resume in different words, and 1 you have isn't mentioned." Primary button: "Tailor resume · 3 suggested changes".
  - If all required skills are strong: "Your resume already speaks this job's language. Tailoring is optional." Tailor resume becomes a secondary button; "Mark applied" becomes primary. Use the Kestrel Works job for this case (Outline Systems is Maya's current employer, so it must not appear as a job) (Skills match 11 of 12).
  - If the only gaps are skills the user said "I don't" to: "Tailoring won't close these gaps, and we won't add skills you don't have. You decide if this job is worth it."
  The number of suggested changes updates live as the user answers "I have this / I don't".

4. "Resume readability" row (collapsed by default): "Reads cleanly in applicant tracking systems · 6 of 6 checks". Expanded: text-based PDF, standard section headings, dates as Month YYYY, contact details in the body (not header), no tables or columns, one profile link. Footnote in small text: "No tool can promise an ATS pass. These checks make sure the software reads your resume correctly. People still read it."

B. TAILOR RESUME becomes one step (no progress bar, no skills check):
- Top summary strip, before → after, updating as changes are accepted: "Required skills 6 of 9 → 9 of 9" · "Preferred 1 of 3" (unchanged) · "Readability 6 of 6".
- Show only the 3 suggested changes. Each change row shows which keyword it adds, as a chip ("adds: Design systems"). Use the posting's exact words, plus the short form where relevant ("Web Content Accessibility Guidelines (WCAG)").
- Keep the flagged change (A/B testing) as is: Reject preselected, because the user said "I don't" or never confirmed it.
- No change repeats a keyword more than needed. Add a small note: "We match the posting's words once, in real lines. Repeating keywords doesn't help and recruiters notice."
- Download PDF is enabled once every change is reviewed.

C. The Northstar posting text must name exactly these 12 skills, so a tester who reads the posting sees the same words.
```

---

## Prompt H — Job detail split view: posting + sticky fit panel (paste after Prompt G)

```
Redesign the JOB DETAIL layout so the posting and the fit analysis are both visible in the first fold at 1440x900. Keep all content and logic from Prompt G. Use only existing design system tokens and components.

1. COMPACT HEADER (max 140px tall, full width)
Monogram, title, company on line 1; facts row on line 2: Full-time · 3-5 yrs · Senior · New York / Hybrid · $145k-$170k. Save and Open posting buttons on the right. Any banner (e.g. "may be closed", "Did you apply?") sits directly above the header, one line tall, dismissible.

2. TWO COLUMNS below the header, 24px gap:
LEFT (60%): "The posting". White surface card. It scrolls inside its own area (height = viewport minus header), with a thin top fade when scrolled. At the top of the card, one legend line in small text: "Highlighted: ✓ 7 you match · ~ 2 in other words · ⊘ 3 missing". The posting text names exactly the 12 skills from Prompt G.
RIGHT (40%): "Fit panel". Sticky; it never scrolls away. If its content is taller than the space, only the middle section scrolls and the action footer stays pinned.

3. FIT PANEL content, top to bottom:
a) Rules, collapsed by default to one line: "4 of 5 rules fit · ✕ Salary below your floor" with a chevron. Expanded, it shows the 5 rule rows from Prompt G.
b) Skills match (always open): "Skills match: 7 of 12", the 3 segmented bars (Required technical 4 of 6, Required non-technical 2 of 3, Preferred 1 of 3), then the chips in 3 groups (Strong, In other words, Missing with "I have this / I don't").
c) Resume readability, collapsed to one line: "Reads cleanly · 6 of 6 checks".
d) PINNED FOOTER: the recommendation sentence from Prompt G (one or two lines) plus the buttons. Primary changes with the recommendation (Tailor resume · 3 suggested changes, or Mark applied). Secondary: Hiring team. Tertiary text button: Mark applied or Tailor resume, whichever is not primary.

4. SKILLS HIGHLIGHTED INSIDE THE POSTING (the key feature)
Every mention of the 12 skills in the posting text is marked, and each style is distinct without color:
- Strong: brand-soft background + small ✓ after the word.
- In other words: 2px dotted underline in brand + small ~ after the word.
- Missing: 1px dashed outline box in ink-400 + small ⊘ after the word.
Hover or keyboard focus on a highlight shows the same evidence popover as the chip (resume line, or "Posting says X, your resume says Y", or Required/Preferred + I have this / I don't).
Clicking a chip in the Fit panel scrolls the posting to the first mention of that skill and pulses its highlight twice (300ms, respects reduced motion). If a skill is mentioned more than once, the chip popover shows "Mentioned 2 times" with up/down arrows to jump between mentions.
When the user answers "I have this" on a missing skill, its highlights in the posting update to a neutral "confirmed" style (ink outline, ✓ in ink) and the counts and recommendation update live.

5. RESPONSIVE
Below 1200px wide: one column. A sticky summary bar sits under the header: "4/5 rules · 7/12 skills · [Tailor resume]". Clicking the bar opens the Fit panel as a 420px side sheet from the right. The posting fills the page.

6. ACCESSIBILITY
Highlights are real text marks, not images. Every popover can be opened with the keyboard (Tab to the highlight, Enter to open, Esc to close). The legend line explains the 3 symbols in words for screen readers.

Remove the old "Your next steps" column and the full-width fit sections from Prompt G. Their content now lives in the Fit panel.
```

---

## Prompt I — Job detail: header in the posting card + hiring team avatars (paste after Prompt H)

```
Update the JOB DETAIL screen to match the latest wireframe (SeekFolio – Wireframes, frame "02 Job detail (split)", the edited copy). Keep all content and logic from Prompts G and H. Use only existing design system tokens and components. Brand name is SeekFolio.

1. MORE ROOM FOR THE POSTING
- Remove the full-width header band. Put a small "← Back" text link at the top left of the page, above the two columns.
- Move the job header INSIDE the left posting card, at its top: monogram (NS), title "Senior Product Designer", facts line "Northstar Studio · Full-time · 3–5 yrs · Senior · New York / Hybrid · $145k–$170k", and Save + Open posting ↗ buttons on the right. Under it, the legend line: "Highlighted: ✓ 7 you match · ~ 2 in other words · ⊘ 3 missing". Then a 1px divider.
- The two columns now start right under "← Back", so both cards are taller. The posting card scrolls inside itself; its header stays fixed at the top of the card while the posting text scrolls under it (thin fade at the top edge when scrolled).
- The fit panel on the right starts at the same top line as the posting card, stays sticky, and keeps its pinned footer.
- At 1440x900, the whole layout (Back link, both cards, pinned footer) fits in one screen with no page scroll.

2. HIRING TEAM BUTTON WITH AVATARS (pinned footer)
- Footer buttons: primary "Tailor resume · 3 changes" and secondary "Hiring team · 5". Remove the old plain "Hiring team" button.
- The secondary button starts with an avatar stack: initials circles (24px, overlapping by 6px, 2px surface-colored ring), using brand-soft fill with brand ink initials in Instrument Sans SemiBold 10px. No photos.
- Show at most 3 avatars. If there are more than 3 people, add a 4th circle "+N" (surface fill, ink-300 ring). Example: PS, JL, AR, +2 · "Hiring team · 5".
- 1 to 3 people: show only their avatars and "Hiring team · N". 0 people: no avatars, label "Find the hiring team" (opens the E4 empty state from Prompt 3).
- The label always shows the total count so users do not have to count circles. Screen readers read: "Hiring team, 5 people".

3. HIRING TEAM SIDE SHEET (opens from that button, 480px from the right, page dimmed behind)
Header: "Hiring team · 5", close ✕, sub line "Northstar Studio · Senior Product Designer", and a mono row "FOUND IN" with source tags: Posting · Company site · Added by you.
List, in this order (hiring manager, then recruiter, then team, then people the user added):
- PS Priya Shah · Design Lead · tag HIRING MANAGER. LinkedIn: linkedin.com/in/priya-shah. Email: priya@northstarstudio.com, tag "Posting".
- JL Jordan Lee · Technical Recruiter · tag RECRUITER. LinkedIn link. Email: jobs@northstarstudio.com, tag "Company site", helper line "Shared careers inbox, not a personal email".
- AR Alex Rivera · Staff Product Designer · tag TEAM. LinkedIn only.
- MK Mina Kaur · Product Manager · tag TEAM. LinkedIn only.
- DT Dev Thomas · Engineering Manager · tag ADDED BY YOU. No links yet, helper line "You added this person. Add their LinkedIn or email when you have it."
Row behaviour:
- Collapsed row: avatar, name, role tag, role, then small buttons "in ↗" (opens LinkedIn in a new tab) and "Email" (expands the row). If there is no public email, show a dashed, muted "No email" chip instead. Never show a guessed email.
- One row expanded at a time. Expanded row shows LINKEDIN (link + "Open ↗") and EMAIL (address + source tag + "Copy", toast "Email copied"), then buttons "Draft message" (primary, opens the outreach draft from Prompt 3, addressed to this person) and "Open LinkedIn ↗".
- Last item: dashed "+ Add a person" row with helper "Paste a LinkedIn URL or email". Added people get the ADDED BY YOU tag.
Footer note, small text: "SeekFolio never guesses emails or messages anyone for you. You choose who to contact and send it yourself."
After "Mark as sent" in the outreach draft, that person's row shows mono "SENT · DEC 2" and their avatar in the Job detail stack gets a small ✓.

4. ACCESSIBILITY
The avatar stack is part of one button (one tab stop). Each row's links are real links with visible focus. Esc closes the sheet and returns focus to the Hiring team button.
```

---

## Prompt J — Tighter spacing, resume layout kept, per-job resume versions, work links (paste after Prompt I)

```
Make these 4 changes. Keep all content and logic from Prompts G, H and I. Use only existing design system tokens and components; if a new spacing or component is needed, add it to the Design system page first.

1. JOB DETAIL SPACING: SKIP THIS SECTION, replaced by Prompt K
Use the 4/8 spacing scale and these exact values at 1440x900:
- Top nav: 56px tall.
- "← Back" row: 32px tall, 8px above it and 8px below it. Back sits on the left; on the same row, on the right, show small mono text "Found Dec 1 · Posted 2 days ago" so the row carries information.
- Posting card: 20px padding. Job header inside it is 2 lines (title row 28px, facts row 20px) with 8px between them, then the legend line 12px below, then a divider 12px below. Total header block max 104px.
- Fit panel: 16px padding, 12px between sections, 8px between a label and its content.
- Page side margins 32px, 16px gap between the two columns.
Result: the posting text starts within the first 220px of the page, and at least 14 lines of posting text are visible at 1440x900. No empty band anywhere is taller than 24px.

2. TAILOR RESUME: THE USER'S OWN RESUME LAYOUT NEVER CHANGES
The user uploaded their resume as PDF or Word. Tailoring edits words only. It never changes the layout, fonts, sizes, margins, section order, columns or page count.
- The preview on the right is the user's actual resume (as uploaded), not a generic template. Changed words are highlighted in brand-soft in place, inside the original lines.
- Each change is a text edit inside an existing line or bullet (add, swap or remove words). No new sections, no reordering, no reformatting.
- If a change would push text onto a new line or a new page, show a warning on that change row: "This makes the bullet 1 line longer. Your resume stays at 1 page." or "This would push your resume to 2 pages. Shorten it?" with "Ask AI to shorten" / "Keep anyway".
- Download in the same format the user uploaded: Word in, Word out; PDF in, PDF out. Same file name plus the job: "Maya Chen – Resume – Northstar Studio.pdf".
- Small note under the preview: "Only your words change. Your layout, fonts and spacing stay exactly as you uploaded them."
- If a PDF can't be edited cleanly (for example a scanned file), say so before tailoring: "We can't edit this PDF without changing its layout. Upload the Word version to keep your design exactly." Buttons: "Upload Word file" / "Use suggestions as a list" (shows the changes as text the user copies into their own file).

3. ORIGINAL VS TAILORED RESUME, PER JOB
- Tailored changes belong to this job only. The original resume in Profile never changes unless the user edits it in Profile.
- On Job detail, in the fit panel footer above the buttons, add a "Resume for this job" selector with 2 options:
  ○ Original · "Maya Chen – Resume.pdf · updated Nov 20"
  ● Tailored for Northstar Studio · "3 changes · Dec 2" with "View changes"
  Before tailoring, only Original exists and the second option reads "Not tailored yet".
- "Mark applied" saves which version was used; Application detail shows "Resume sent: Tailored for Northstar Studio" with a link to open it.
- In Profile > My resume: show the original at the top ("Your original. Tailoring never changes it."), with "Replace file". Below it, a list "Tailored versions" (one row per job: company, date, number of changes, Open / Delete).
- On the Tailor review screen, add a small text link "Make this change in my original too" on each accepted change. It asks to confirm: "Also add this to your original resume in Profile? Future jobs will start from it." Default is off.

4. PORTFOLIO AND WEBSITE LINKS
- Profile > new row "My work links": add up to 3 links with a label each, e.g. Portfolio (mayachen.design), Case study, LinkedIn. Optional note per link, e.g. "Password: shared on request". Validate it is a real URL; show the domain only in lists.
- Empty state on that page: "Add your portfolio so you can share it in one click when you message the hiring team." Button "Add a link".
- In the outreach and follow-up drafts (Prompt 3 S10 and S13): under the message, an "Include links" row with a checkbox chip for each saved link. Portfolio is checked by default. Checked links are added as plain text at the end of the message ("Portfolio: mayachen.design"), so they copy with it. If no links are saved, show "Add your portfolio" which opens the Profile form in a side sheet and returns to the draft.
- The hiring team side sheet footer note stays: the user copies and sends the message themselves.
```

---

## Prompt K — One spacing system for every screen (replaces section 1 of Prompt J)

```
The last spacing change went too far: content touches the edges, there is no top margin inside cards, and the fit panel feels crammed. Fix it with ONE spacing system and apply it to EVERY screen: Jobs, Job detail, Tailor resume, Hiring team sheet, Outreach draft, Applied, Application detail, Profile, and all empty/error states. Ignore the spacing values in Prompt J section 1; keep everything else from Prompts I and J.

1. SPACING TOKENS (add to the Design system page, use only these)
space-1 4 · space-2 8 · space-3 12 · space-4 16 · space-5 24 · space-6 32 · space-7 40 · space-8 48.
Rule of thumb: 8 inside a group (label → value, icon → text), 16 between items in a list, 24 between sections and inside cards, 32–40 around the page. Never 0 between a divider or card edge and content.

2. PAGE FRAME (all screens)
- Top nav 64px tall, 40px side padding.
- Page side margins 40px (24px below 1280px wide). Content max width 1360px, centered.
- 24px between the nav and the first row (Back link or page title). 16px between that row and the cards. 24px bottom padding so cards never touch the bottom edge.
- Page title (Jobs, Applied, Profile, Tailor resume): 28px, 8px to its sub line, 24px to the content.
- Two-column layouts: 24px gap between columns.

3. CARDS AND SHEETS (all screens)
- Card padding 24px on all sides. Side sheet padding 24px; 16px between blocks; header 24px from the top.
- After a divider: 20px before the next content. Before a divider: 20px.
- Section heading inside a card: 24px above it, 8px below it.
- Body text line height 1.5; 12px between paragraphs.
- List rows: min 56px tall, 16px vertical padding, 1px divider between rows.

4. JOB DETAIL SPECIFICS
- Posting card header: monogram + title row, 8px, facts row, 12px, legend line, then 20px, divider, then 24px before "HAVEN / PRODUCT & DESIGN". The posting text never starts flush under the divider.
- Remove the visible "Fit panel" title. It is an internal name. The panel starts with "Does this job fit you?".
- Fit panel padding 24px; 24px between its sections (rules, skills, readability), each separated by a divider with 20px on both sides.
- Missing skills: ONE compact row per skill, not stacked blocks. Row = missing chip + Required/Preferred tag + "I have this" / "I don't" as small text buttons (32px tall) on the right, all on one line. 8px between rows. Same for "In other words" chips: one row, 8px gap.
- When the fit panel's middle scrolls, keep 24px top padding visible and fade the content under the panel's top edge. Content is never cut by a hard edge.
- Pinned footer: 20px padding, 16px between the recommendation text, the resume picker and the buttons. Resume picker = 2 options side by side (Original · "Maya Chen – Resume.pdf" / Tailored for this company or "Not tailored yet"). Maya HAS a resume in sample data; never show "No file uploaded" for her. Buttons in one row with 12px gap: primary, secondary, then "Mark applied" as a text button in the same row.
- First fold check at 1440x900: Back row, the full posting header, at least 10 lines of posting text, and the fit panel's rules + skills summary are visible, with the spacing above. If something has to give, the fit panel's middle scrolls; spacing does not shrink.

5. OTHER SCREENS
- Jobs: 16px between job cards, 24px card padding, filters row 16px above the list.
- Tailor resume: 24px between change cards; preview card 24px padding; 16px between the preview and the "Layout kept" box.
- Hiring team and outreach sheets: 16px between person rows, 24px around the draft block, 16px between the draft and "Include links".
- Applied and Application detail: table rows 56px min; timeline items 16px apart.
- Profile: left section list 8px between items; 24px between cards on the right.

6. DEMO CONTROLS
Move "Demo controls" to a 32px round button in the bottom-left corner, 16px from the edges, above all content but never covering text or buttons. Hide it when "Test mode" is on.

7. CHECK
After the change, compare every screen to the tokens above. No element may touch a card or page edge, and no gap may be a value outside the scale.
```

---

## Prompt M — Final flow (Dec 4). Paste after Prompt K, in four parts: M1, M2, M3, M4

Paste one part, check the result, then paste the next. For each part, attach screenshots of the matching frames from the "FINAL SCREENS · Dec 4" section in Figma (01–11).

Final frames: https://www.figma.com/design/GGfJic1yZtLBB9x1ITvRQz?node-id=63-419

### M1 — New rules, navigation and sample data (attach frame 01)

```
Update the existing SeekFolio app to the final flow. Keep the design system, logo, tokens and the Prompt K spacing. The attached wireframes are grayscale: use them for layout and content only, and style with our design system.

Where this conflicts with anything I asked earlier, THIS wins.

PRODUCT
SeekFolio does the job-search busywork (finding jobs, finding people, drafting, sending, tracking) and the user approves every step. Tagline: "More replies, less busywork."

RULES (they replace earlier ones)
- Gmail is SEND-ONLY. SeekFolio never reads the inbox. No automatic status changes, no email proof cards, no forwarding address.
- Status comes only from the user: the "Did you apply?" prompt, check-ins, or changing it by hand.
- Nothing is sent without a click. Email can be sent from the user's connected Gmail (this replaces "the user always copies and sends it themselves"). LinkedIn stays "copy and open".
- Show only verified email addresses, with the source and confidence.
- Never invent skills, metrics or referrals. No % match scores.
- Every status change shows a toast with "Undo", which restores the previous status and counts.
- This is a prototype: simulate Gmail, LinkedIn and Hunter with sample data. Do not call real services. Nothing is really sent.

NAVIGATION (every screen)
Four pill tabs: Today · Jobs · Applied · Profile. Today is the home screen. Job detail, Tailor resume and the side sheets keep "Jobs" active. Application detail keeps "Applied" active.

SAMPLE DATA (one shared source, so screens never disagree)
Today's date in the demo: Thursday, Dec 4, 2026. User: Maya Chen, Product Designer, 5 years, Seattle. maya.chen@gmail.com. Background: University of Washington, Outline Systems, Brightline.
New jobs, not acted on yet (the New tab):
1. Kestrel Works · Product Designer · 4–6 yrs · Seattle / Hybrid · $155k–$185k · today · all 5 rules fit · skills 11 of 12
2. Tidepool Labs · Senior Product Designer · 5+ yrs · Remote US · $160k–$190k · today · all 5 rules fit · skills 9 of 12 · you know 2 people
3. Common Ground · Product Designer · 3–5 yrs · Remote US · $150k–$175k · 1 day ago · 4 of 5 (Figma not stated) · skills 8 of 12 · hiring team found
4. Alder Studio · Product Designer · 3–5 yrs · Remote US · $150k–$170k · 2 days ago · all 5 rules fit · skills 6 of 12
In progress (started, not applied):
- Northstar Studio · Senior Product Designer · 3–5 yrs · New York / Hybrid · $145k–$170k · 2 days ago · 4 of 5 (salary below your floor) · skills 7 of 12 · resume tailored · you know Sam Ortiz · hiring team of 5
Applications (6):
- Lumen Health · Product Designer II · applied Nov 27 · Waiting · message to Dana Cole, Recruiter, Nov 28
- Fernway · Senior Product Designer · applied Nov 24 · Waiting · emailed recruiter Nov 28
- Juniper Bank · Senior Product Designer · applied Dec 2 · Waiting · 1 message
- Marlow · Product Designer · applied Dec 3 · Waiting · no message
- Orbit Labs · Senior Product Designer · applied Nov 22 · Interview · 2 messages
- Pinewood · Product Designer · applied Nov 10 · No reply · 2 follow-ups
Day counts = days since applied. This week: 2 replies, 1 interview.
```

### M2 — Today and Jobs (attach frames 01, 02, 02b, 02c)

```
1. TODAY (new home screen)
- Headline "Good morning, Maya", sub line "Thursday, Dec 4 · 3 things need you today · about 15 minutes". Top right: "THIS WEEK · 2 replies · 1 interview · ↑ 1 vs last week".
- Left column, "Needs you · 3", sorted by what gets a reply soonest:
  a) "Heard back from Lumen Health?" · Product Designer II · applied Nov 27, 7 days ago. Note: "One tap updates the status. SeekFolio can't see your inbox, so it asks." Buttons: Interview · Replied · Rejected · Nothing yet. "Nothing yet" offers a follow-up draft.
  b) "Follow up with Fernway? · day 6" · "you emailed their recruiter on Nov 28 · no reply marked". Draft follow-up · Snooze 3 days · Let it go.
  c) "Did you apply to Northstar Studio?" · "You opened the posting today at 9:14 AM · tailored resume ready". Yes, mark applied · Not yet · Not interested.
- Below: "New matches · 4" showing 2 rows (Tidepool Labs, Common Ground) with Save and Not interested, and "See all in Jobs →".
- Right column: "This week" (2 replies, 1 interview, 6 applied; "Outreach sent for 4 of 6 applications. Counts come from your updates."; "Reached someone: 2 replies from 4 jobs. No outreach: 0 replies from 2 jobs.") and "Working for you" (Gmail · sends only when you click; LinkedIn connections · 412 · imported Nov 30; Job sources · 3 job boards · updated 6:00 AM; link to Connected accounts).
- Answering an item removes it from the list, updates the counts and shows an Undo toast. When the list is empty: "You're all caught up." with one button, "See new jobs".

2. JOBS
- Title "Jobs". Sub line "4 new matches since yesterday · 3 things need you in Today →" (links to Today).
- Search + "Sort: Newest" (other option: Best fit).
- Under the search bar: a "Filters" chip row with dropdown chips "Work setup", "Posted", "Industry", "Company size" and the hint "Quick filters only. Your saved rules are on the left." A chip with a choice turns solid and shows the value. Chips only narrow the list; they never change the "rules fit" count and are not saved.
- Left: "Your fit rules" card, top to bottom:
  JOB TITLES (multi-select chips, "2 selected", "Show jobs with any of these titles."): selected chips are solid with ✓ (Product Designer, UX Designer); unselected are outlined with + (UX/UI Designer, Design Consultant); dashed "+ Add title" lets the user type their own. Titles decide WHICH jobs appear. They are not one of the 5 fit rules, so the "5 rules" count on job cards does not change.
  Then a divider, then Level Senior, Experience 5 years, Location Remote or hybrid, Salary floor $150,000, then WORK AUTHORIZATION (select, same style as the others): "I don't need sponsorship" (default), "Needs H-1B sponsorship", "Needs other visa sponsorship". A rule set to "I don't need" does not count, so the card says "5 rules"; with a sponsorship choice it counts and the card says "6 rules". Choosing H-1B shows a checkbox, checked by default: "Also show companies with past H-1B filings (public records)".
  MUST-HAVE SKILLS (checklist, "1 selected", "A job must mention every skill you check."): checkboxes Figma (checked), Design systems, Prototyping, Accessibility (WCAG), Usability testing, then "+ Add skill". Footnote "Skills come from your resume and the postings you view." Last, a link "More rules: deal-breakers ⌄" that expands to companies and industries to never show. Checking more skills means fewer jobs, so show the live count of matching jobs near the tab counts. NO "Edit fit rules" link. Under the fields: "Changes apply right away." Changing a field updates the list and shows "Rules saved · Undo". Profile > Fit rules edits the same settings.
- Right: one wide list. REMOVE the old "Needs you" column.
- Above the list: tabs "New · 4 | Saved · 3 | In progress · 1" and "From 3 job boards · updated 6:00 AM".
  New = jobs not acted on, newest first. Saved = saved jobs. In progress = tailored or company site opened, not applied. A job sits in one tab only: tailoring or opening the posting moves it to In progress; marking applied moves it to Applied.
- Card: monogram, title, company. Actions on the right: "Save" and "Not interested" (never "Skip"). One facts line (type · years · location · salary · posted). Divider. Rules summary with ✓ or ✕ and the reason, then the skills tag. Last line: "Your way in: …". No "NEW" tag.
- Skills tag (a count, never a % score), based on the share of skills matched:
  75% or more: "Strong match · Skills 9 of 12", solid brand background, white text.
  50–74%: "Partial match · Skills 7 of 12", brand-soft background, dashed border, ink text.
  Below 50%: plain text "Skills 4 of 12", no tag.
  Use the same tag on Today's New matches.
- In progress cards: tag "TAILORING 1 OF 3" while changes are still waiting, or "RESUME TAILORED" once all are reviewed, main button "Continue" (opens Job detail), plus "Not interested".
- "Not interested" removes the card with an Undo toast. Saving moves it to Saved.
- Each tab has an empty state with one sentence and one button.
```

2c. JOBS WITH A VISA RULE (frame 02c): when Work authorization is "Needs H-1B sponsorship", show only jobs that sponsor or have past filings. Each card adds one honest label after the skills tag, one of: "Sponsors H-1B · says so in the posting", "Past H-1B filings · public records", "No sponsorship · says so in the posting", "Not stated". Never promise that a company will sponsor. Hidden jobs are not lost: a dashed row at the end of the list says "2 more jobs are hidden by your visa rule: 1 says no sponsorship, 1 doesn't say." with a "Show them" link. Tab reads "New · 2 of 4". Cards read "All 6 rules fit".

### M3 — Job detail, tailoring, Your way in, Send (attach frames 03, 03a, 03b, 03d, 03e, 03c, 04, 04b, 05, 06)

```
1. JOB DETAIL: keep the current split view (posting card + pinned fit panel). Four actions, each next to what it relates to, all visible without scrolling:
- Posting header: "Save" and "Apply on company site ↗" (opens a simulated company page; returning shows "Did you apply?", see M4).
- "YOUR WAY IN" strip under the header: one avatar stack, "You know Sam Ortiz · 5 on the hiring team", and a "Reach out · 6" button without avatars. This is the ONLY way into the Your way in sheet (no "See all" link).
- Fit panel footer: resume line or "Apply with" choice, then "Tailor resume" and "Create cover letter" side by side. Once a tailored version exists, the first reads "Edit tailored resume".
- One solid button at a time: before tailoring, "Tailor resume" is solid; once the tailored version is ready, "Apply on company site" is solid and the others are outlined. The line above the picker changes to "Your tailored resume for this job is ready. Apply on the company site when you are."
- "Create cover letter" opens the Cover letter page (see 2b). After approval the button reads "View cover letter".
- "Reads cleanly · 6 of 6 checks" stays visible above the footer.

- Resume choice (this replaces the always-visible "Resume for this job" radios):
  BEFORE tailoring (frame 03): no radios. One line "Your resume: Original · Resume.pdf · Nov 20", then "Tailor resume" (solid) and "Create cover letter".
  PART-WAY (frame 03a), at least one change decided and some still waiting: no radios, View or Download. Footer reads "Tailoring in progress · 1 of 3 changes reviewed. Continue to view and download your tailored resume." and "Until then you'd apply with: Original · Resume.pdf". "Continue tailoring" (solid, opens Tailor resume at the first waiting change) and "Create cover letter". Apply stays available and records Original.
  AFTER approved changes (frame 03b): "APPLY WITH" radios, "Tailored for Northstar · 3 changes" first and selected, then "Original". On the "APPLY WITH" row, right side: "View" and "Download PDF" links that act on the SELECTED resume (Word if the user uploaded Word). Buttons: "Edit tailored resume" and "Create cover letter".
  The radios only set which file is attached and recorded with the application. They never change any button.
- Which state shows depends on the job's data. Add a Demo control "Reset Northstar to not tailored", so a test run can start from the before state.

1a. APPLY POPUP (frames 03d, 03e). "Apply on company site" is never disabled. When the tailored resume is NOT ready (not started, or part-way), clicking it first opens a centered 560px popup over a dimmed page. When the tailored resume is ready (frame 03b), it goes straight to the company site with no popup.
- Not started (03d): title "Apply with your original resume?". Body "Employers often search resumes for the exact words in the posting. Right now your resume says some of them differently." Compare card: "REQUIRED SKILLS, AS IS 6 of 9" → "AFTER TAILORING 9 of 9". Example line: "Example: “component library” becomes “design systems”, because the posting says so." Then: "No one can promise a shortlist, but matching the posting's words helps your resume get found. You approve every change, and nothing untrue is added." Buttons: "Tailor resume" (primary, opens Tailor resume) and "Apply anyway ↗" (outline, opens the company site in a new tab and starts the "Did you apply?" prompt). Small link "Don't show this again" (saved in Profile > Settings).
- Part-way (03e): title "Apply before finishing your tailoring?". Body "You have reviewed 1 of 3 changes. If you apply now, your original resume is used, not the tailored one." Same compare card ("AFTER FINISHING"), "Your tailored resume is saved. You can come back to it any time." Buttons: the same label as the Finish button on Job detail (primary) and "Apply anyway ↗".
- The numbers come from the job's real skill match. Never show a % chance, and never promise a shortlist.

1b. RESUME PREVIEW (560px side sheet, frame 03c), opened by "View":
- Title is the selected resume ("Tailored for Northstar" or "Original"), sub "3 changes · Dec 2 · PDF, same layout as your original".
- Toggle "Highlight changes" (on by default, tailored only). The page shows the user's own resume layout with changed lines highlighted.
- Buttons: "Download PDF" (primary), "Edit changes" (tailored only, opens Tailor resume). Close with ✕ or Esc, returning focus to "View".
- "Saves as 'Maya Chen – Resume – Northstar Studio.pdf'. Upload this file on the company site." Highlights are never in the downloaded file.
- After download show a toast "Downloaded".

2. SKILLS: show on Job detail, decide on Tailor resume.
- Job detail only SHOWS what matches, what is in other words, and "Missing from your resume". REMOVE "I have this" / "I don't" from Job detail. Footer button: "Tailor resume".
- Tailor resume starts with a card "Not in your resume. Which of these are true?" with "Nothing is added until you approve the change." One row per missing skill: "I have this" / "I don't".
  "I have this": optional field "Where did you use it?", then a new AI draft change appears. Row reads "✓ You have this · Undo".
  "I don't": row reads "Not added · Undo". The skill is never drafted.
- Never draft a skill the user has not confirmed (this removes the old flagged "unconfirmed skill" change). Sample state: Customer research confirmed (change 03); A/B testing and SQL basics unanswered. "3 suggested changes · 2 skills to confirm".
- Everything else on Tailor resume stays: layout never changes, per-job version, scanned-PDF state.

2a. TAILOR RESUME LAYOUT, EDITING AND DOWNLOAD (frame 04). Replaces the earlier two-column widths.
- Two equal columns (50/50, 24px gap): skills card and changes on the left, "Resume preview" on the right. Stack below 1100px, with the preview second.
- Resume preview: the full page at readable size, header with "Highlight changes" toggle, "Click any line to edit it yourself". Dashed lines = waiting (original text shown); highlighted = accepted or edited.
- Each change card: "Accept", "Reject", "Edit", "Ask AI to edit". "Edit" (or clicking the line in the preview) turns that line into a text field in place, prefilled with the suggested line, with "Save line" / "Cancel" and a page-length check ("Fits on 1 page").
- Each change has one status: waiting, accepted, rejected or edited. "Save line" sets edited, which counts as approved. Every decision can be undone.
- "Download PDF" unlocks when no change is waiting. Beside it: "N changes left to review. Download unlocks when each one is accepted, edited or rejected." SeekFolio never judges the wording; it only tracks that the user decided.
- Skill questions are optional and never block Download. Unanswered skills are left off. Saying "I have this" adds a new waiting change, which locks Download again until decided.
- Job detail shows the tailored resume (radios, View, Download PDF) only when no change is waiting.

2b. COVER LETTER (new page, attach frame 04b). Optional step.
- "← Back to job", title "Cover letter", sub "Senior Product Designer · Northstar Studio · Optional".
- Left: AI draft block (dashed, "AI DRAFT · YOU APPROVE · CLICK ANY PARAGRAPH TO EDIT"). Contact line "Maya Chen · Seattle · maya.chen@gmail.com · mayachen.design". Under each paragraph show its source in small mono text (FROM: THE JOB POSTING / YOUR TAILORED RESUME / YOUR RESUME + "I HAVE THIS" / YOUR WORK LINKS). Use the letter text from the frame.
- Right: choices "Addressed to" (Priya Shah / Hiring team), "Length" (Short / Standard), "Tone" (Warm / Formal), "Highlight" (Accessibility, Design systems, Customer research, Prototyping). Changing one redrafts, with Undo; warn before overwriting the user's own edits.
- Card "Only true things go in": only resume, posting and confirmed skills; no made-up numbers or referrals; "Left out: A/B testing and SQL basics. You haven't confirmed them."
- Buttons: "Approve letter" (primary), "Ask AI to edit". "Copy text", "Download PDF", "Download Word" are disabled until approved. After approval the dashed block becomes a solid card; editing again returns it to draft.
- Saved for this job only. Mark applied keeps this version in Application detail ("Cover letter: Northstar Studio · v1").
- On the Send sheet, add an "Include" chip "Cover letter (PDF)", off by default, shown only when approved.

3. YOUR WAY IN (side sheet, 520px; replaces the old Hiring team sheet)
- Location control: "Near this role · New York" (default) | "Near me · Seattle" | "Anywhere".
- YOU KNOW · from your LinkedIn import: Sam Ortiz · 1st · Senior Product Designer · New York · "You worked together at Outline Systems, 2021–2022" · "Ask for referral".
- HIRING TEAM · 3 in New York: Priya Shah (Hiring manager, Design Lead, ✓ Verified · Hunter 94%), Alex Rivera (Staff Product Designer, No verified email), Mina Kaur (Product Manager, ✓ Verified · Hunter 91%, 2nd connection via Sam). Each has Message and a LinkedIn link.
- "2 more outside New York: Jordan Lee (Recruiter, Remote US) and Dev Thomas (San Francisco)" with Show.
- FIND MORE ON LINKEDIN · opens in your account: "Your 2nd connections at Northstar Studio", "University of Washington alumni at Northstar", "People who also worked at Outline Systems". No counts on these, because we don't have that data.
- "+ Add a person". Footnote: "Locations are 'Based in', from LinkedIn profiles".
- If a location has nobody: say so and offer "Show anywhere".

4. SEND (side sheet, opened by Message)
- "← Your way in", "Message Priya Shah". Channel: "Email · send from Gmail" | "LinkedIn · copy and open".
- From maya.chen@gmail.com (Gmail connected). To priya@northstarstudio.com (✓ Verified · Hunter 94%). Subject "Senior Product Designer role · accessibility work".
- AI draft block, "Based on: your resume + the posting": "Hi Priya, I just applied for the Senior Product Designer role. Northstar's focus on accessible tools for independent makers is close to my work: at Outline Systems I led a WCAG 2.2 audit of our design system. Would you be open to a 15-minute call next week? Thanks, Maya". Actions: Shorter, More formal, Ask AI to edit.
- Include chips: Portfolio (on), Case study, Tailored resume PDF (on).
- "It's 7:40 PM in New York. Best time: 9:00 AM her time, tomorrow." Buttons: "Schedule · 9:00 AM ET" (primary), "Send now", "Save draft".
- Footnote: "Nothing is sent until you click. It goes from your Gmail and shows in your Sent folder. Replies arrive in your Gmail."
- After Schedule: toast "Scheduled to Priya Shah · 9:00 AM ET from your Gmail · Undo", and her row shows "Scheduled · Dec 5, 9:00 AM ET".
- The draft assumes Maya has applied. If the job is not marked applied, open with "I'm applying for…" instead.
- If there is no verified email, default to the LinkedIn channel.
```

### M4 — Did you apply, Applied, Profile (attach frames 07–11)

```
1. "DID YOU APPLY?" card, bottom left of Job detail, when the user returns after "Apply on company site".
- "Did you apply to Northstar Studio?" · Yes, mark applied · Not yet · Not interested · "Skip it and this waits in Today. Nothing is marked without your answer."
- It stays until answered or closed. It is not a timed toast. It never covers the footer buttons.
- Yes: status Applied with the resume version used, then an Undo toast. Not yet: close. Not interested: remove the job, with Undo.

2. APPLIED
- "6 applications." / "2 waiting on you." Groups: Waiting 4, Interview 1, No reply 1.
- Rows: monogram, title, company · applied date · message summary, day count, "Follow up →" on Lumen and Fernway.

3. APPLICATION DETAIL (Lumen Health)
- Status menu to change by hand (Waiting, Replied, Interview, Rejected, No reply) with an Undo toast.
- Card: "DAY 7 · Heard back? No reply marked yet. You can follow up." Follow up · Snooze 3 days · Let it go. Max 2 nudges per job.
- Timeline: Nov 27 applied, resume v1 saved; Nov 28 message to Dana Cole; Dec 3 nudge. Right side: Resume used, Messages sent.

4. PROFILE: left list Fit rules · My resume · My work links · Connected accounts · Settings.
- Resume and links: keep as built.
- Connected accounts: "What SeekFolio can do for you, and exactly what it can see. Turn anything off at any time."
  Gmail: Connected · "Send emails you approve · only when you click Send or Schedule" · "Send-only access. SeekFolio can't read your inbox." · Disconnect.
  LinkedIn connections: 412, imported Nov 30 from the user's own export file · Update file · "We never log in to LinkedIn or read it for you."
  Your background for LinkedIn searches: University of Washington · Outline Systems · Brightline · Edit.
  Email lookups (Hunter): 18 of 25 left this month; verified emails only.
  "Download or delete my data".
  States: Connected, Not connected, Needs attention ("Google access expired. Sending is paused; drafts are kept." + Reconnect Gmail). Add the last two to Demo controls.

CHECK before you finish
- No text anywhere says SeekFolio reads email or changes status by itself.
- Four tabs on every screen.
- The same company, role, date and status everywhere.
- These paths work end to end: (a) Today → check-in → Undo; (b) Jobs → In progress → Northstar → Tailor → Apply on company site → Did you apply → Applied; (c) Job detail → Your way in → Message Priya → Schedule → Undo.
```

---

## Prompt N — First-time user flow (Dec 6). Paste after Prompt M (attach frames O1–O7)

Build the screens a new user sees before reaching Today. Use the same design system, no top tabs (only the logo, and "Save and finish later" on steps 1 to 4). Every screen is a centered white card on the paper background. Steps 1 to 4 show "STEP n OF 4 · NAME" with four progress bars, "← Back" bottom left and the main button bottom right. Sample user: Maya Chen.

O1. WELCOME (sign up). Title "Find the right jobs. Apply with your real experience." Buttons "Continue with Google" (primary) and "Continue with email". Note: "Signing in does not connect Gmail. We ask for Gmail only when you first send a message, and only to send." Three ticks: you approve every change to your resume; nothing is sent without your click; we never submit applications. "Log in" top right for returning users.

O2. STEP 1, UPLOAD RESUME. Drop zone (PDF or Word, up to 5 MB) and "Choose file". "Your resume stays private." Link "Type your experience instead" for people with no file. Continue is disabled until a file is read. If the file is a scanned image with no text, say so and ask for a text version. Never change the user's file.

O3. STEP 2, CHECK WHAT WE FOUND ("Is this you?"). Left: Name, Current title, Location, Years of experience, Portfolio or website, Email, all editable. Right: "Skills we found · 10" as removable chips (Figma, Interaction design, Prototyping, Usability testing, Wireframing, Component library, Accessibility, Cross-functional collaboration, Stakeholder communication, B2B SaaS) and a dashed "+ Add a skill". Note: later, when a job wants a skill the user didn't list, we ask first. Never add a skill the user has not confirmed. Button "Looks right, continue".

O4. STEP 3, WHAT ARE YOU LOOKING FOR. These become the fit rules on the Jobs page, prefilled from the resume. Left: Job titles (multi-select chips: Product Designer ✓, UX Designer ✓, UX/UI Designer, Design Consultant, Design Lead, + Add title), Level and Experience, Location, Work setup chips (Remote ✓, Hybrid ✓, On-site). Right: Salary floor, Work authorization (I don't need sponsorship / Needs H-1B sponsorship / Needs other visa sponsorship), Must-have skills checklist (Figma checked). Same rules as on Jobs.

O5. STEP 4, PEOPLE YOU KNOW (optional). Three numbered steps to export the LinkedIn Connections file (Settings, Data privacy, Get a copy of your data; pick Connections), "Open LinkedIn ↗" (opens linkedin.com in a new tab), and a drop zone for Connections.csv. "We never log in to LinkedIn. We only match company names. Delete any time in Profile." Footer: "Skip for now" link and a Continue button that is disabled until a file is added.

O6. FINDING YOUR FIRST MATCHES (loading, no step bar). Progress bar and a list: ✓ Read your resume, ✓ Set your fit rules, ● Searching 3 job boards (Checked 2 of 3 so far), ○ Checking each posting against your skills, ○ Looking for people you know. "You can close this page. Your matches will be waiting on the Jobs page." If nothing matches, say so and offer to loosen one rule.

O7. YOU'RE SET. "We found 4 matches for you, Maya." "All 4 fit your 5 rules. 2 of them have people you know." Two preview rows (Kestrel Works, Strong match · Skills 11 of 12; Tidepool Labs, Strong match · Skills 9 of 12, you know 2 people) and "+ 2 more in your list". Box "How SeekFolio works with you": nothing is sent without your click; Gmail is connected only when you first send, and only to send, never reading the inbox; we never submit applications. Button "See my matches →" opens the Jobs page directly, on the New tab with the 4 matches listed. This is the first screen after setup; Today is reached from the nav. Show this flow only once per user.

## After Figma Make — a quick check before testing

1. Open the Design system page. Does every color on the screens appear there? If not, Make hard-coded something, so ask it to fix that.
2. Walk the 3 test tasks from start to finish. Every button on the path must do something.
3. Do a slop check: no sparkles, no gradients, no Inter, no % match scores.
