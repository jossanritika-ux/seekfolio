API_DIR := seekfolio-api
TRUSTSTORE := $(API_DIR)/.mvn/truststore.jks

# On a TLS-intercepting corporate network the JDK cannot reach Maven Central
# with its stock trust anchors. `make trust` builds a local truststore; if it
# exists, every Maven invocation below uses it. On a normal network it is
# absent and nothing changes.
ifneq ($(wildcard $(TRUSTSTORE)),)
MAVEN_TLS := -Djavax.net.ssl.trustStore=$(CURDIR)/$(TRUSTSTORE) -Djavax.net.ssl.trustStorePassword=changeit
endif

MVN := MAVEN_OPTS="$(MAVEN_TLS) $$MAVEN_OPTS" ./mvnw

.PHONY: check verify run trust hooks clean

## check: unit tests only — fast, no Docker required
check:
	cd $(API_DIR) && $(MVN) -q test

## verify: full build and all tests, including Testcontainers integration tests (needs Docker)
verify:
	cd $(API_DIR) && $(MVN) verify

## run: start the API on port 8081
run:
	cd $(API_DIR) && $(MVN) spring-boot:run

## trust: build the local Java truststore for TLS-intercepting networks
trust:
	./tools/make-truststore.sh

## hooks: install the git hooks (git does not version-control .git/hooks)
hooks:
	install -m 0755 tools/pre-commit .git/hooks/pre-commit
	@echo "installed .git/hooks/pre-commit"

## clean: remove build output
clean:
	cd $(API_DIR) && $(MVN) -q clean
