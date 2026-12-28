import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const css = readFileSync(new URL("../seekfolio-site/styles.css", import.meta.url), "utf8");
const svg = readFileSync(new URL("../seekfolio-site/assets/check.svg", import.meta.url), "utf8");

test("checkbox tick is white: check.svg strokes white and no rule inverts it", () => {
  assert.match(svg, /stroke="white"/);
  const rule = css.split("\n").find((l) => l.startsWith(".check.on::after"));
  assert.ok(rule, ".check.on::after rule exists");
  assert.match(rule, /assets\/check\.svg/);
  assert.doesNotMatch(rule, /invert\(|brightness\(/);
  assert.doesNotMatch(css, /invert\(/);
});
