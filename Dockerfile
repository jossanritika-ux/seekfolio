# Container image for seekfolio-api. Render has no native Java runtime, so the API
# ships as an image; the VPS deploy (Caddy in front of a plain `java -jar`) is
# unaffected and keeps using the same jar.
#
# Build from the REPOSITORY ROOT, so that .dockerignore applies:
#   docker build -t seekfolio-api .
#
# Nothing here sets SPRING_PROFILES_ACTIVE, PORT, SEEKFOLIO_BIND_ADDRESS or any
# SEEKFOLIO_* value: those are environment variables of the host (see
# docs/deployment/infra-setup.md section 3). The defaults in application.yml and
# application-prod.yml therefore keep working unchanged.

# ---------------------------------------------------------------------------
# Stage 1 — build the jar with a full JDK and the repository's Maven wrapper.
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jdk-noble AS build

# unzip is REQUIRED, not a convenience. Without it the Maven wrapper rewrites its
# distributionUrl from -bin.zip to -bin.tar.gz (mvnw, "select .zip or .tar.gz")
# but still checks the download against distributionSha256Sum, which
# .mvn/wrapper/maven-wrapper.properties records for the zip — so the build fails
# the integrity check even on a perfect network.
RUN apt-get update \
    && apt-get install --no-install-recommends --yes unzip ca-certificates \
    && rm -rf /var/lib/apt/lists/*

# OPTIONAL, for a laptop on a TLS-intercepting corporate network only: the same
# problem `make trust` solves for Maven on the host. Pass the proxy's CA with
#   docker build --secret id=proxy_ca,src=/path/to/proxy-ca.pem .
# and the wrapper's download succeeds. A CA certificate is a public trust anchor,
# not a credential; it is mounted into THIS stage only, never copied, and the
# runtime stage below starts from a clean image, so nothing reaches the image.
# With no secret the step is a no-op and the stock trust anchors are used, which
# is the case on Render's builder.
# Both trust stores are needed: wget fetches Maven itself over the OS store,
# then Maven resolves dependencies over the JDK's own cacerts.
RUN --mount=type=secret,id=proxy_ca,target=/tmp/proxy-ca.pem \
    if [ -s /tmp/proxy-ca.pem ]; then \
      cp /tmp/proxy-ca.pem /usr/local/share/ca-certificates/proxy-ca.crt \
      && update-ca-certificates \
      && csplit -z -s -f /tmp/proxy-ca- -b '%02d.crt' /tmp/proxy-ca.pem '/BEGIN CERTIFICATE/' '{*}' \
      && for cert in /tmp/proxy-ca-*.crt; do \
           keytool -importcert -noprompt -trustcacerts -cacerts -storepass changeit \
                   -alias "proxy-$(basename "$cert" .crt)" -file "$cert"; \
         done; \
    fi

WORKDIR /build

# The wrapper downloads Maven itself (see .mvn/wrapper/maven-wrapper.properties),
# so only these four paths are needed before dependencies can be resolved.
# Copying them separately keeps the dependency layer cached across source edits.
#
# No truststore: seekfolio-api/.mvn/truststore.jks is git-ignored, excluded by
# .dockerignore, and absent from a clean clone. It exists only for a laptop on a
# TLS-intercepting corporate network (`make trust`), where the Makefile hands it
# to Maven. A builder reaches Maven Central with the stock trust anchors, so the
# image build needs none and must never contain one.
COPY seekfolio-api/mvnw ./
COPY seekfolio-api/.mvn/wrapper .mvn/wrapper
COPY seekfolio-api/pom.xml ./
RUN ./mvnw -B -ntp dependency:go-offline -DskipTests -DskipITs

COPY seekfolio-api/src src
# Tests are NOT run here. The integration tests (*IT) start Testcontainers, which
# needs a Docker daemon that an image build does not have; `make check` and
# `make verify` are where the suite runs.
RUN ./mvnw -B -ntp package -DskipTests -DskipITs \
    && cp target/seekfolio-api-*.jar /build/app.jar

# ---------------------------------------------------------------------------
# Stage 2 — run on a JRE. No compiler, no Maven, no build cache.
# Alpine rather than the Ubuntu variant: same Temurin 21 JRE, 361 MB against
# 492 MB, and the app is pure Java (Tomcat and the PostgreSQL driver need no
# glibc-only native library). A jlink'd runtime would be smaller again, at the
# cost of pinning the module set by hand; not worth it at this size.
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine AS runtime

# Unprivileged: nothing in the app writes to disk, so the account owns no path
# it needs to change, and the jar stays root-owned and read-only to it.
RUN adduser --system --uid 10001 --shell /sbin/nologin --disabled-password seekfolio

WORKDIR /app
COPY --from=build --chown=root:root /build/app.jar /app/app.jar

USER 10001

# A 512 MB host (Render's free plan) kills a JVM that sizes its heap from the
# machine's memory rather than the container's. Set as an image default only
# because a value for JAVA_TOOL_OPTIONS in the host's environment replaces this
# one outright — Render's own setting still wins. Matches the value documented
# in docs/deployment/infra-setup.md section 3.
ENV JAVA_TOOL_OPTIONS="-Xmx300m -XX:MaxMetaspaceSize=128m -XX:+UseSerialGC"

# Informational only. The port actually bound comes from `server.port`, which the
# prod profile reads from PORT, and the interface from SEEKFOLIO_BIND_ADDRESS.
EXPOSE 8081

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
