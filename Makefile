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
# Deliberately NOT applied to `check`: unit tests need no credentials, and the
# pre-commit hook runs `check`, so loading secrets there would put real
# credentials in the test JVM's environment on every commit.
LOAD_ENV = set -a; [ -f "$(ENV_FILE)" ] && . "$(ENV_FILE)"; set +a;

MVN := MAVEN_OPTS="$(MAVEN_TLS) $$MAVEN_OPTS" ./mvnw

.PHONY: check verify run trust hooks clean

## check: unit tests only — fast, no Docker required, no secrets loaded
check:
	@cd $(API_DIR) && $(MVN) -q test

## verify: full build and all tests, including Testcontainers integration tests (needs Docker; socket found by tools/docker-env.sh)
verify:
	@dockerenv="$$($(CURDIR)/tools/docker-env.sh)" || exit 1; eval "$$dockerenv"; $(LOAD_ENV) cd $(API_DIR) && $(MVN) verify

## run: start the API on port 8081
run:
	@$(LOAD_ENV) cd $(API_DIR) && $(MVN) spring-boot:run

## trust: build the local Java truststore for TLS-intercepting networks
trust:
	./tools/make-truststore.sh "$(PROXY_CA_CN)"

## hooks: install the git hooks (git does not version-control .git/hooks)
hooks:
	install -m 0755 tools/pre-commit .git/hooks/pre-commit
	@echo "installed .git/hooks/pre-commit"

## clean: remove build output
clean:
	@cd $(API_DIR) && $(MVN) -q clean
