// The hosted demo shows invented postings and has features that only simulate what they would do, and says so.
// Decided by the address, so a local copy that reads real job boards keeps its own wording.
export const isDemo = (loc = globalThis.location) => /(^|\.)seekfolio\.(org|pages\.dev)$/.test(loc?.hostname ?? "");

const NOTES = {
  jobs: "these postings and companies are invented.",
  job: "this posting and company are invented.",
  live: "this posting and company are invented.",
  message: "nothing is sent from here. No email or LinkedIn message goes out.",
  tailor: "suggestions are sample text, not written by AI from your resume.",
  cover: "letters are built from sample text, not written by AI from your resume.",
  applied: "follow-ups are not really sent.",
  app: "follow-ups are not really sent.",
  "profile/accounts": "Gmail and LinkedIn are not really connected.",
  "profile/resume": "the resume shown here is sample text. A file you add in onboarding is read in this browser and never uploaded.",
};

export const demoNote = (route, part) =>
  `Demo: ${NOTES[`${route}/${part}`] ?? NOTES[route] ?? "this is a portfolio demo. Jobs are invented, and some features only simulate what they would do."}`;
