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
# Usage: tools/make-truststore.sh [certificate-common-name-substring]
# On a normal (non-intercepted) network you do not need this at all.

set -euo pipefail

CN_MATCH="${1:-Corporate}"
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$REPO_ROOT/seekfolio-api/.mvn/truststore.jks"
STOREPASS="changeit"

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "This script reads the macOS System keychain; adapt it for other platforms." >&2
    exit 1
fi

JAVA_HOME_RESOLVED="${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}"
CACERTS="$JAVA_HOME_RESOLVED/lib/security/cacerts"
KEYTOOL="$JAVA_HOME_RESOLVED/bin/keytool"

[[ -f "$CACERTS" ]] || { echo "No cacerts at $CACERTS" >&2; exit 1; }

PEM="$(mktemp -t seekfolio-ca)"
trap 'rm -f "$PEM"' EXIT

security find-certificate -a -p -c "$CN_MATCH" /Library/Keychains/System.keychain > "$PEM"
COUNT="$(grep -c 'BEGIN CERTIFICATE' "$PEM" || true)"
if [[ "$COUNT" -eq 0 ]]; then
    echo "No certificate matching '$CN_MATCH' in the System keychain." >&2
    echo "If you are not behind an intercepting proxy, you do not need this." >&2
    exit 1
fi

mkdir -p "$(dirname "$OUT")"
rm -f "$OUT"
cp "$CACERTS" "$OUT"
chmod u+w "$OUT"

# Split the PEM bundle so each certificate is imported under its own alias.
awk -v dir="$(dirname "$PEM")" -v base="$(basename "$PEM")" '
    /BEGIN CERTIFICATE/ { n++ }
    n > 0 { print > (dir "/" base "." n ".pem") }
' "$PEM"

i=1
while [[ -f "$PEM.$i.pem" ]]; do
    "$KEYTOOL" -importcert -noprompt -trustcacerts \
        -keystore "$OUT" -storepass "$STOREPASS" \
        -alias "proxy-ca-$i" -file "$PEM.$i.pem" >/dev/null
    rm -f "$PEM.$i.pem"
    i=$((i + 1))
done

echo "Wrote $OUT ($COUNT proxy certificate(s) added to the JDK trust anchors)."
echo "The Makefile picks it up automatically."
