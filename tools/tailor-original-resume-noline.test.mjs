// tailor-original-resume.test.mjs on a resume with no skills line: the skill is added as a last line "Skills: <skill>".
// Run with: node --test tools/tailor-original-resume-noline.test.mjs
globalThis.SEEKFOLIO_NO_SKILLS_LINE = true;
await import("./tailor-original-resume.test.mjs");
