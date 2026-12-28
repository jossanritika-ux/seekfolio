// The "Popping up now" ladder (today-ladder.js) and the API's copy of it (JobTodayController.java) pick the same step
// and the same postings: both run the cases in seekfolio-api/src/test/resources/today-ladder-cases.json, and the two
// step tables are compared here. The wording of each step is pinned too.
// Run with: node --test seekfolio-site/tests/today-ladder.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { LADDER, ladder, ladderText, recentIn } from "../today-ladder.js";

const root = new URL("../../", import.meta.url);
const { now, cases } = JSON.parse(readFileSync(new URL("seekfolio-api/src/test/resources/today-ladder-cases.json", root), "utf8"));
const java = readFileSync(new URL("seekfolio-api/src/main/java/design/seekfolio/jobs/JobTodayController.java", root), "utf8");

for (const c of cases) {
  test(`same answer as the API: ${c.name}`, () => {
    const S = { ...c.state, jobState: Object.fromEntries(c.state.hidden.map((id) => [id, "hidden"])) };
    const got = ladder((hours, opts) => recentIn(c.jobs, S, hours, opts, Date.parse(now)), S);
    assert.equal(got.step, c.step);
    assert.deepEqual(got.items.map((j) => j.id), c.ids);
  });
}

test("the step table is the API's, in the same order", () => {
  const where = { FULL: "full", COUNTRY: "country", ANY: "any" }, hours = { DAY: 24, WEEK: 168 };
  const steps = [...java.matchAll(/new Step\("([^"]+)", (DAY|WEEK), (true|false), Where\.(FULL|COUNTRY|ANY)\)/g)]
    .map(([, key, h, titles, w]) => ({ key, hours: hours[h], titles: titles === "true", place: where[w] }));
  assert.equal(steps.length, 6);
  assert.deepEqual(LADDER.map(({ key, hours: h, titles, place }) => ({ key, hours: h, titles, place })), steps);
  assert.match(java, /"7d-country"\) && !within/, "the country step needs a state or city");
  assert.match(java, /"7d-anywhere"\) && !country/, "the anywhere step needs a country");
});

test("each step keeps its wording", () => {
  const S = { country: "US", region: "Washington", city: "Seattle" };
  assert.deepEqual(ladderText("24h", S), { span: "last 24 hours" });
  assert.deepEqual(ladderText("7d", S), { span: "last 7 days" });
  assert.deepEqual(ladderText("7d-country", S), { span: "last 7 days · United States", note: "None in Seattle, Washington yet, so showing the United States." });
  assert.deepEqual(ladderText("7d-anywhere", S), { span: "last 7 days · all locations", note: "None in Seattle, Washington or the United States yet, so showing all locations." });
  assert.deepEqual(ladderText("7d-anywhere", { country: "DE" }), { span: "last 7 days · all locations", note: "None in Germany yet, so showing all locations." });
  const all = { span: "last 7 days · all new jobs", note: "Nothing new for your job titles, so showing all new postings." };
  assert.deepEqual(ladderText("7d-all-titles", S), all);
  assert.deepEqual(ladderText("7d-all-titles-anywhere", S), all);
});
