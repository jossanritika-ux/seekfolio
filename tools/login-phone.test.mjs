// The signed-out pages on a phone: the desk scene stands on top of the card, which in one column
// would put it over the sign-in form, so it must not be shown there. Also guards that no page
// points at a share image that no longer exists.
// Run with: node --test tools/login-phone.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync, existsSync } from "node:fs";

const SITE = new URL("../seekfolio-site/", import.meta.url);
const read = (name) => readFileSync(new URL(name, SITE), "utf8");

// The rules that apply below a width, as one string: everything inside the last @media (max-width: 800px).
function phoneRules(css) {
  const at = css.indexOf("@media (max-width: 800px)");
  assert.notEqual(at, -1, "the page has a phone breakpoint");
  let depth = 0, end = at;
  for (let i = css.indexOf("{", at); i < css.length; i++) {
    if (css[i] === "{") depth++;
    else if (css[i] === "}" && --depth === 0) { end = i; break; }
  }
  return css.slice(at, end + 1);
}

for (const page of ["login.html", "hero-prototype.html"]) {
  test(`${page}: the desk scene is not shown on a phone`, () => {
    const html = read(page);
    const rules = phoneRules(html);
    assert.match(rules, /\.hero-figure/, "the phone rules mention the scene");
    const hides = rules
      .split("}")
      .filter((block) => /\.hero-figure\s*(,|\{)|\.hero-figure\s*$/m.test(block.split("{")[0] || ""))
      .some((block) => /display:\s*none/.test(block));
    assert.ok(hides, "the scene is display:none on a phone");
    // The class that reveals it with script must be put back down too, or it reappears.
    assert.match(rules, /\.hero-stage\.up\s+\.hero-figure/, "the revealed state is covered as well");
  });
}

test("no page points at the removed share image", () => {
  for (const page of ["index.html", "login.html"]) {
    const html = read(page);
    assert.ok(!html.includes("og-image"), `${page} has no og:image`);
    assert.ok(!html.includes("summary_large_image"), `${page} does not promise a large card`);
  }
  assert.ok(!existsSync(new URL("og-image.png", SITE)), "the stale share image is gone");
});
