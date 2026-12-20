# M3-lite: Job detail and Tailor resume only (attach frames 03, 03a, 03b, 03c, 03d, 03e, 04)

Paste everything below the line into Figma Make. Cover letter, Your way in and Send are left out on purpose to save credits; they are built in Claude Code.

---

Update the existing SeekFolio app: only the JOB DETAIL, APPLY POPUP, RESUME PREVIEW and TAILOR RESUME screens. Keep everything else as it is. Use the attached frames for layout, content and states. They are grayscale, so keep the design system for color, type and spacing.

1. JOB DETAIL: keep the current split view (posting card + pinned fit panel). Four actions, each next to what it relates to, all visible without scrolling:
- Posting header: "Save" and "Apply on company site ↗" (opens a simulated company page in a new tab; when the user returns, show a simple card "Did you apply on this job?" with "Yes, I applied" and "Not yet").
- "YOUR WAY IN" strip under the header: one avatar stack, "You know Sam Ortiz · 5 on the hiring team", and a "Reach out · 6" button without avatars. For now it opens a simple side sheet that says "Your way in is coming next" with a close button. No "See all" link.
- Fit panel footer: resume line or "Apply with" choice, then "Tailor resume" and "Create cover letter" side by side. Once a tailored version exists, the first reads "Edit tailored resume".
- One solid button at a time: before tailoring, "Tailor resume" is solid; once the tailored version is ready, "Apply on company site" is solid and the others are outlined. The line above the picker changes to "Your tailored resume for this job is ready. Apply on the company site when you are."
- "Create cover letter" opens a simple page that says "Cover letter is coming next" with "← Back to job".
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
