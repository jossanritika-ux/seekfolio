#!/usr/bin/env bash
#
# Build a Java truststore for networks that do TLS interception (corporate
# proxies such as Zscaler). Maven talks to Maven Central over TLS; the JDK
# ships its own truststore and does not consult the macOS System keychain,
# so on an intercepted network every download fails with:
#
#   PKIX path building failed: unable to find valid certification path
#
# This copies the JDK's own cacerts and adds the interception root(s) found in
# the macOS System keychain. Output is git-ignored — it is machine-specific.
#
# Usage: tools/make-truststore.sh <certificate-common-name-substring>
#    or: make trust PROXY_CA_CN="<substring>"
#
# On a normal (non-intercepted) network you do not need this at all.

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$REPO_ROOT/seekfolio-api/.mvn/truststore.jks"
STOREPASS="changeit"
KEYCHAIN="/Library/Keychains/System.keychain"

usage() {
    cat >&2 <<'USAGE'
Usage: tools/make-truststore.sh <certificate-common-name-substring>
   or: make trust PROXY_CA_CN="<substring>"

The proxy CA is specific to your network, so you must name it; there is no
sensible default. To find it, look at what your network presents for Maven
Central and read the issuer chain:

  openssl s_client -connect repo.maven.apache.org:443 -showcerts </dev/null 2>/dev/null \
    | grep -E '^ *[0-9]+ s:'

The last entry is the root your machine trusts. Pass a distinctive part of its
CN, for example the organisation name. If the leaf certificate is genuinely
issued by a public CA, your traffic is not being intercepted and you do not
need this script.
USAGE
    exit 2
}

# Exactly one argument. A CN containing spaces has to arrive as a single
# argument, so a second one means the caller did not quote it — and matching on
# only the first word would silently widen what gets trusted. Refuse instead.
if [[ $# -gt 1 ]]; then
    echo "Expected exactly one argument, got $#: $*" >&2
    echo "A CN containing spaces must be quoted, e.g." >&2
    echo "  make trust PROXY_CA_CN=\"Acme Inc\"" >&2
    echo >&2
    usage
fi

CN_MATCH="${1:-}"
[[ -n "$CN_MATCH" ]] || usage

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "This script reads the macOS System keychain; adapt it for other platforms." >&2
    exit 1
fi

JAVA_HOME_RESOLVED="${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}"
CACERTS="$JAVA_HOME_RESOLVED/lib/security/cacerts"
KEYTOOL="$JAVA_HOME_RESOLVED/bin/keytool"

[[ -f "$CACERTS" ]] || { echo "No cacerts at $CACERTS" >&2; exit 1; }
[[ -f "$KEYCHAIN" ]] || { echo "No system keychain at $KEYCHAIN" >&2; exit 1; }

WORK="$(mktemp -d -t seekfolio-ca)"
# Remove the whole working directory, so split certificates cannot leak if
# keytool fails part-way through the import loop.
trap 'rm -rf "$WORK"' EXIT

BUNDLE="$WORK/bundle.pem"
security find-certificate -a -p -c "$CN_MATCH" "$KEYCHAIN" > "$BUNDLE" || true

if ! grep -q 'BEGIN CERTIFICATE' "$BUNDLE" 2>/dev/null; then
    echo "No certificate matching '$CN_MATCH' in $KEYCHAIN." >&2
    echo >&2
    usage
fi

# Split the bundle so each certificate is examined and imported individually.
awk -v dir="$WORK" '
    /BEGIN CERTIFICATE/ { n++ }
    n > 0 { print > (dir "/cert-" n ".pem") }
' "$BUNDLE"

# Import only certificate-authority certificates. A CN substring can match
# server or client certificates issued by the same organisation, and putting a
# non-CA certificate into the trust anchors is both useless and misleading.
imported=0
for cert in "$WORK"/cert-*.pem; do
    [[ -e "$cert" ]] || continue

    if ! openssl x509 -in "$cert" -noout -text 2>/dev/null \
            | grep -A1 'X509v3 Basic Constraints' | grep -q 'CA:TRUE'; then
        subject="$(openssl x509 -in "$cert" -noout -subject 2>/dev/null || echo '<unreadable>')"
        echo "skipping non-CA certificate: $subject" >&2
        continue
    fi

    if [[ $imported -eq 0 ]]; then
        rm -f "$OUT"
        mkdir -p "$(dirname "$OUT")"
        cp "$CACERTS" "$OUT"
        chmod u+w "$OUT"
    fi

    imported=$((imported + 1))
    "$KEYTOOL" -importcert -noprompt -trustcacerts \
        -keystore "$OUT" -storepass "$STOREPASS" \
        -alias "proxy-ca-$imported" -file "$cert" >/dev/null
done

if [[ $imported -eq 0 ]]; then
    echo "Matched certificates for '$CN_MATCH', but none of them is a CA." >&2
    echo "Pass the CN of the signing root, not of a server certificate." >&2
    exit 1
fi

echo "Wrote $OUT ($imported CA certificate(s) added to the JDK trust anchors)."
echo "The Makefile picks it up automatically."
