// LinkedIn search links, built from a company and the user's own resume lines. Run with: node --test seekfolio-site/tests/linkedin-search.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { schoolsOf, employersOf, searchLinks } from "../linkedin-search.js";
import { RESUME } from "./fixtures/synthetic-resume.mjs";

test("the company links: people at, and 2nd connections", () => {
  const [people, second] = searchLinks("Acme & Sons");
  assert.deepEqual(people, ["People at Acme & Sons", "https://www.linkedin.com/search/results/people/?keywords=Acme%20%26%20Sons"]);
  assert.deepEqual(second, ["Your 2nd connections at Acme & Sons", "https://www.linkedin.com/search/results/people/?keywords=Acme%20%26%20Sons&network=%5B%22S%22%5D"]);
});

test("schools come from the resume's own lines, de-duplicated, at most 3", () => {
  assert.deepEqual(schoolsOf(RESUME), ["University of Washington"]);
  const lines = ["University of Washington, Seattle", "B.F.A. from Rhode Island School of Design", "Stanford University | MS HCI (2018)", "University of Washington", "Boston College", "Led a workshop at School of Rock and shipped a product people loved a lot."];
  assert.deepEqual(schoolsOf(lines), ["University of Washington", "Rhode Island School of Design", "Stanford University"]);
  assert.deepEqual(schoolsOf(null), []);
});

test("past employers only from dated lines with exactly one name left, else nothing", () => {
  assert.deepEqual(employersOf(RESUME), ["Northwind Apps"]);
  assert.deepEqual(employersOf(["Acme Corp | Senior Product Designer | Jan 2020 – Present", "Globex | UX Designer | Seattle, WA | 2017-2020", "Built things from 2019 - 2021 at several places, Amazing Co", "University of X 2010 - 2014", "Studio Nine, Berlin", "Initech | 2015 - 2017"]), ["Acme Corp", "Globex", "Initech"]);
  assert.deepEqual(employersOf(["Worked at a company I will not name 2015 - 2017"]), []);
});

test("alumni links add the school and the employer to the company, keeping the company out of its own list", () => {
  const links = searchLinks("Figma", { schools: ["University of Washington"], employers: ["Northwind Apps", "Figma"] });
  assert.deepEqual(links.map(([l]) => l), ["People at Figma", "Your 2nd connections at Figma", "University of Washington alumni at Figma", "Northwind Apps alumni at Figma"]);
  assert.equal(links[2][1], "https://www.linkedin.com/search/results/people/?keywords=University%20of%20Washington%20Figma");
});
