// The hosted demo has features that only simulate what they would do, and says so.
// Decided by the address, so a local copy that reads real job boards keeps its own wording.
export const isDemo = (loc = globalThis.location) => /(^|\.)seekfolio\.(org|pages\.dev)$/.test(loc?.hostname ?? "");

const NOTES = {
  jobs: "these are real postings; some features only simulate what they would do.",
  job: "confirm this posting on the company's own site.",
  live: "confirm this posting on the company's own site.",
  message: "nothing is sent from here. No email or LinkedIn message goes out.",
  tailor: "suggestions are sample text, not written by AI from your resume.",
  cover: "letters are built from sample text, not written by AI from your resume.",
  applied: "follow-ups are not really sent.",
  app: "follow-ups are not really sent.",
  "profile/accounts": "Gmail and LinkedIn are not really connected.",
  "profile/resume": "a resume you add is read in this browser and its text is stored on your account. The file itself is not uploaded.",
};

export const demoNote = (route, part) =>
  `Demo: ${NOTES[`${route}/${part}`] ?? NOTES[route] ?? "this is a portfolio demo. Some features only simulate what they would do."}`;
