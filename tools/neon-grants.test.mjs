// The database grants tools/neon-setup.sh hands out.
//
// seekfolio_crawl used to be given "select on all tables in schema public", which includes users and
// login_tokens (email addresses, and the IP address that asked for a sign-in link), sessions, fit_rules and
// applications — none of which any crawl code path reads. It is now named table by table.
//
// It also pins what seekfolio_api may delete: the daily purge (accounts.CredentialCleanupScheduler) erases a
// deleted account from users and login_tokens, and everything else of theirs goes by ON DELETE CASCADE.
// Run with: node --test tools/neon-grants.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const setup = readFileSync(new URL("./neon-setup.sh", import.meta.url), "utf8");

// The tables named between "grant <privileges> on" and "to <role>;".
const grantedTo = (privileges, role) => {
  const re = new RegExp(`grant ${privileges} on\\s+([^;]*?)\\s+to ${role};`, "g");
  return [...setup.matchAll(re)].flatMap(([, tables]) => tables.split(",").map((t) => t.trim()).filter(Boolean));
};

const CRAWL_TABLES = ["board", "board_probe_miss", "crawl_board_success", "crawl_request", "crawl_request_board",
  "crawl_status", "flyway_schema_history", "job", "job_raw"];
const PERSONAL = ["users", "login_tokens", "sessions", "fit_rules", "applications", "profiles", "resumes",
  "consents", "saved_jobs", "saved_searches", "alert_log", "user_identities"];

test("the crawl role is not given select on every table", () => {
  assert.equal(/grant select on all tables in schema public to[^;]*seekfolio_crawl/.test(setup), false);
  assert.match(setup, /grant select on all tables in schema public to seekfolio_api;/);
});

test("the crawl role reads only the tables a crawl touches", () => {
  assert.deepEqual(grantedTo("select", "seekfolio_crawl").sort(), CRAWL_TABLES);
});

test("no table holding personal data is readable by the crawl role", () => {
  const readable = new Set(grantedTo("select", "seekfolio_crawl"));
  for (const table of PERSONAL) {
    assert.equal(readable.has(table), false, `${table} must not be readable by seekfolio_crawl`);
  }
});

test("the crawl role writes no table it cannot read", () => {
  const readable = new Set(grantedTo("select", "seekfolio_crawl"));
  for (const table of grantedTo("insert, update, delete", "seekfolio_crawl")) {
    assert.equal(readable.has(table), true, `${table} is written but not readable`);
  }
});

test("the api role can delete the rows the account purge removes", () => {
  const deletable = new Set(grantedTo("insert, update, delete", "seekfolio_api"));
  for (const table of ["users", "login_tokens", "sessions"]) {
    assert.equal(deletable.has(table), true, `the purge deletes from ${table}`);
  }
});

test("the file says these grants are for a new database", () => {
  assert.match(setup, /grants of a NEW database/);
});
