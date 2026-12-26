API_DIR := seekfolio-api
TRUSTSTORE := $(API_DIR)/.mvn/truststore.jks
ENV_FILE := $(CURDIR)/.env

# Certificate common-name to look for when building the truststore (see `trust`).
# Override per network, e.g. `make trust PROXY_CA_CN="Acme Inc"`.
PROXY_CA_CN ?=

# On a TLS-intercepting corporate network the JDK cannot reach Maven Central
# with its stock trust anchors. `make trust` builds a local truststore; if it
# exists, every Maven invocation below uses it. On a normal network it is
# absent and nothing changes.
ifneq ($(wildcard $(TRUSTSTORE)),)
MAVEN_TLS := -Djavax.net.ssl.trustStore=$(CURDIR)/$(TRUSTSTORE) -Djavax.net.ssl.trustStorePassword=changeit
endif

# Neither Spring Boot nor make reads a .env file on its own, so load it here and
# export it into the environment the app inherits — that is what makes
# SEEKFOLIO_DB_PASSWORD in .env actually take effect. Absent .env is fine.
#
# This sources .env as shell, while seekfolio-prototype/server.py parses the same
# file literally. Single-quote every value so both readers agree; see README
# section 5.
#
# Deliberately NOT applied to `check` or `verify`: unit tests need no credentials,
# and the pre-commit hook runs `check`, so loading secrets there would put real
# credentials in the test JVM's environment on every commit. See SCRUB_ENV.
LOAD_ENV = set -a; [ -f "$(ENV_FILE)" ] && . "$(ENV_FILE)"; set +a;

# Why the test targets differ from `run`, `crawl` and `audit`, which all load .env:
#
# Spring reads the process environment as a property source, and relaxed binding maps
# SEEKFOLIO_ACCOUNTS_DEV_SIGN_IN_ENABLED onto seekfolio.accounts.dev-sign-in-enabled,
# outranking application.yml. Setting that in .env is a legitimate thing to want for
# `make run`, but it used to reach the test JVM through `verify` and fail four tests
# (AccountsPropertiesTest, SecurityConfigurationTest) on a machine that had it, while
# the same commit passed in a clean clone. SEEKFOLIO_DB_PORT in .env reaches
# spring.datasource.url the same way. .env is git-ignored, so none of it is visible to
# the commit under test — the suite's answer must not depend on it.
#
# So `check` and `verify` do two things: they do not source .env at all, and they unset
# every SEEKFOLIO_* and SPRING_* variable already exported in the calling shell. The
# second half is what makes this general — a variable added to .env, or exported by hand,
# in future cannot reach a test JVM either, with nobody having to remember this problem.
# design.seekfolio.TestEnvironmentHygieneTest fails if one ever does.
#
# Those two prefixes and no others: they are the namespaces that bind to application
# configuration. DOCKER_HOST and TESTCONTAINERS_* are left alone — `verify` needs them and
# sets them itself from tools/docker-env.sh — as is everything else the toolchain reads.
# sed -E, not a basic-regex \| alternation: BSD sed (macOS) does not accept that one and
# silently matches nothing, which would make this whole thing a no-op that still looks right.
SCRUB_ENV = unset $$(env | sed -nE 's/^((SEEKFOLIO|SPRING)_[A-Za-z0-9_]*)=.*/\1/p') 2>/dev/null || true;

MVN := MAVEN_OPTS="$(MAVEN_TLS) $$MAVEN_OPTS" ./mvnw
# spring-boot:run forks the app in a second JVM that MAVEN_OPTS does not reach; hand it the same truststore
# (empty on a normal network, where no truststore exists).
RUN_TLS := $(if $(MAVEN_TLS),-Dspring-boot.run.jvmArguments="$(MAVEN_TLS)")

.PHONY: check verify audit run crawl crawl-worker rederive-places trust hooks hooks-test record-fixtures probe-candidates import-boards probe-boards legal legal-publish-check db-backup db-restore clean

## check: unit tests and the hook tests — fast, no Docker required, no secrets loaded, no SEEKFOLIO_* from the environment
check: hooks-test
	@$(SCRUB_ENV) cd $(API_DIR) && $(MVN) -q test

## hooks-test: prove the pre-commit hook refuses staged secrets and lets clean commits through (runs as part of check)
hooks-test:
	@tools/test-hooks.sh

## verify: full build and all tests, including Testcontainers integration tests (needs Docker; socket found by tools/docker-env.sh). Same answer with or without .env — see SCRUB_ENV
verify:
	@dockerenv="$$($(CURDIR)/tools/docker-env.sh)" || exit 1; $(SCRUB_ENV) eval "$$dockerenv"; cd $(API_DIR) && $(MVN) verify

## audit: scan the dependency tree for known vulnerabilities (OWASP dependency-check, fails on CVSS >= 7). Network + NVD feed, slow on first run: NOT part of check or verify. Optional NVD_API_KEY in .env makes it much faster
audit:
	@$(LOAD_ENV) cd $(API_DIR) && $(MVN) -Psecurity -DskipTests -DskipITs verify

## run: start the API on port 8081
run:
	@$(LOAD_ENV) cd $(API_DIR) && $(MVN) $(RUN_TLS) spring-boot:run

## crawl: run ONE crawl against the configured database, then exit (0 unless the crawl could not run). Loads .env. Reaches the REAL job boards, so it refuses unless you pass LIVE_CRAWL=yes; this is what an external scheduler runs every 6 hours (README, "Scheduling the crawl")
crawl:
	@[ "$(LIVE_CRAWL)" = "yes" ] || { echo "refusing: make crawl contacts the REAL job boards. Run it only when you mean to: make crawl LIVE_CRAWL=yes" >&2; exit 1; }
	@$(LOAD_ENV) cd $(API_DIR) && SEEKFOLIO_MODE=crawl $(MVN) -q $(RUN_TLS) spring-boot:run

## crawl-worker: run the emergency crawl worker (no web server; stays up until stopped). It fetches REAL job boards for the requests users queue, so it refuses unless you pass LIVE_CRAWL=yes
crawl-worker:
	@[ "$(LIVE_CRAWL)" = "yes" ] || { echo "refusing: make crawl-worker contacts the REAL job boards. Run it only when you mean to: make crawl-worker LIVE_CRAWL=yes" >&2; exit 1; }
	@$(LOAD_ENV) cd $(API_DIR) && SEEKFOLIO_MODE=crawl-worker $(MVN) -q $(RUN_TLS) spring-boot:run

## rederive-places: refill `countries` and `places` of every stored posting from its saved raw payload, then exit. OFFLINE: no web server, no timer, no request to any board (it cannot make one). Changes those two columns only. Loads .env and writes to the configured database, so it refuses unless you pass REDERIVE=yes
rederive-places:
	@[ "$(REDERIVE)" = "yes" ] || { echo "refusing: make rederive-places rewrites countries and places in the configured database. Run it only when you mean to: make rederive-places REDERIVE=yes" >&2; exit 1; }
	@$(LOAD_ENV) cd $(API_DIR) && SEEKFOLIO_MODE=rederive $(MVN) -q $(RUN_TLS) spring-boot:run

## db-backup: dump the local database to db-backups/ (this Mac's disk, outside the Docker VM; newest 10 kept). Needs the seekfolio-db container running
db-backup:
	./tools/db-backup.sh

## db-restore: recreate the seekfolio-db container if missing and load the newest dump (or FILE=db-backups/x.dump); refuses a non-empty database unless FORCE=1
db-restore:
	./tools/db-restore.sh $(FILE)

## trust: build the local Java truststore for TLS-intercepting networks
trust:
	./tools/make-truststore.sh "$(PROXY_CA_CN)"

## record-fixtures: re-record real job-board payloads (network; rare). On a TLS-intercepting network pass PROXY_CA_CN, as for `trust`
record-fixtures:
	@[ "$(LIVE_CRAWL)" = "yes" ] || { echo "refusing: this contacts the REAL job boards. Run it only when you mean to: add LIVE_CRAWL=yes" >&2; exit 1; }
	@[ -d tools/node_modules ] || { echo "run: cd tools && npm ci --ignore-scripts" >&2; exit 1; }
	@if [ -n "$(PROXY_CA_CN)" ]; then \
	  security find-certificate -a -p -c "$(PROXY_CA_CN)" /Library/Keychains/System.keychain > tools/proxy-ca.pem; \
	  grep -q 'BEGIN CERTIFICATE' tools/proxy-ca.pem || { echo "No certificate matching '$(PROXY_CA_CN)' in the System keychain" >&2; exit 1; }; \
	  NODE_EXTRA_CA_CERTS="$(CURDIR)/tools/proxy-ca.pem" node tools/record-fixtures.mjs; \
	else node tools/record-fixtures.mjs; fi

## legal: regenerate seekfolio-site/{privacy,terms,cookies,takedown,subprocessors}.html from docs/legal/*.md
legal:
	node tools/build-legal.mjs

## legal-publish-check: pre-launch gate, FAILS while any [PLACEHOLDER] or DRAFT remains in the legal pages (NOT part of check)
legal-publish-check:
	node tools/build-legal.mjs --publish-check

## probe-candidates: find which job boards exist for tools/board-candidates.txt and how many roles are open (REAL read-only requests, 1/s; NOT part of check or verify). `make probe-candidates ARGS=--existing` probes the boards already in application.yml
probe-candidates:
	@[ "$(LIVE_CRAWL)" = "yes" ] || { echo "refusing: this contacts the REAL job boards. Run it only when you mean to: add LIVE_CRAWL=yes" >&2; exit 1; }
	node tools/probe-boards.mjs $(ARGS)

## import-boards: read a seed file (one company per line, optional `| provider:token` hints) and probe each company for a Greenhouse, Ashby, Lever or Workday board; hits join the registry as NEW. Loads .env and writes to the configured database. Reaches the REAL provider hosts, so it refuses unless you pass LIVE_CRAWL=yes. Reports counts only
import-boards:
	@[ "$(LIVE_CRAWL)" = "yes" ] || { echo "refusing: make import-boards contacts the REAL job boards. Run it only when you mean to: make import-boards FILE=... LIVE_CRAWL=yes" >&2; exit 1; }
	@[ -n "$(FILE)" ] || { echo "refusing: say which seed file to read: make import-boards FILE=... LIVE_CRAWL=yes" >&2; exit 1; }
	@$(LOAD_ENV) cd $(API_DIR) && SEEKFOLIO_MODE=import-boards SEEKFOLIO_IMPORT_FILE="$(abspath $(FILE))" $(MVN) -q $(RUN_TLS) spring-boot:run

## probe-boards: for every company already in the registry, look for its boards at the providers it is not yet known on. Loads .env and writes to the configured database. Reaches the REAL provider hosts, so it refuses unless you pass LIVE_CRAWL=yes. Reports counts only
probe-boards:
	@[ "$(LIVE_CRAWL)" = "yes" ] || { echo "refusing: make probe-boards contacts the REAL job boards. Run it only when you mean to: make probe-boards LIVE_CRAWL=yes" >&2; exit 1; }
	@$(LOAD_ENV) cd $(API_DIR) && SEEKFOLIO_MODE=probe-boards $(MVN) -q $(RUN_TLS) spring-boot:run

## hooks: install the git hooks (git does not version-control .git/hooks)
hooks:
	install -m 0755 tools/pre-commit .git/hooks/pre-commit
	@echo "installed .git/hooks/pre-commit"

## clean: remove build output
clean:
	@cd $(API_DIR) && $(MVN) -q clean
