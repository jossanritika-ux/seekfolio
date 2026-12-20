#!/usr/bin/env bash
#
# Secret scan over what is STAGED, run by the pre-commit hook (tools/pre-commit).
#
# Why this exists: the repository is local-only, so no hosted scanner (Dependabot, GitHub secret
# scanning) will ever look at it; the check has to happen on this laptop before a commit or never.
#
# gitleaks is used when it is installed. Otherwise a grep-style scan of the lines being ADDED looks
# for: a non-empty value assigned to HUNTER_API_KEY or SEEKFOLIO_DB_PASSWORD, any other password
# assigned a literal, a PEM private key header, and an AWS access key id. A staged .env (other than .env.example) is refused outright.
#
# It never prints a matched value, only the file, the line number and the rule.
#
# Not scanned, because they document or fake these names on purpose: .env.example (empty values),
# Markdown files, test sources under seekfolio-api/src/test/, and the scanner and its own test. Placeholders (<...>, $..., your...,
# changeme, empty, ...) are never a finding. A line that must contain a look-alike can end with the
# marker  secret-scan:allow
#
# Exit status: 0 clean, 1 a finding, 2 the scan itself could not run.
#
# SEEKFOLIO_SECRET_SCAN=builtin forces the built-in scan even when gitleaks is installed (the hook
# test uses it, so the test does not depend on which machine it runs on).

set -euo pipefail

if [ "${SEEKFOLIO_SECRET_SCAN:-}" != "builtin" ] && command -v gitleaks >/dev/null 2>&1; then
    echo "secret-scan: using gitleaks"
    if gitleaks git --help >/dev/null 2>&1; then
        exec gitleaks git --staged --redact --no-banner
    fi
    exec gitleaks protect --staged --redact --no-banner
fi

status=0

# A real .env must never be committed (it is git-ignored, so only `git add -f` gets it here).
while IFS= read -r path; do
    case "$(basename "$path")" in
        .env.example) ;;
        .env | .env.*)
            echo "secret-scan: $path is a secrets file and must not be committed" >&2
            status=1
            ;;
    esac
done < <(git diff --cached --name-only --diff-filter=ACMR)

findings="$(git diff --cached --no-color --unified=0 --diff-filter=ACMR | awk '
function placeholder(v,   l) {
    l = tolower(v)
    if (l == "") return 1
    if (substr(l, 1, 1) == "<" || substr(l, 1, 1) == "$" || substr(l, 1, 1) == "*") return 1
    if (l ~ /^(your|change|replace|placeholder|example|xxx|\.\.\.)/) return 1
    return 0
}
# The value written after "name=" at position i of s (the text from the "=" on), or "" when empty.
function valueAfter(s,   q, v, c, n) {
    sub(/^[ \t]*=[ \t]*/, "", s)
    q = substr(s, 1, 1)
    if (q == "\047" || q == "\042") {
        s = substr(s, 2)
        n = index(s, q)
        return n > 0 ? substr(s, 1, n - 1) : s
    }
    v = ""
    while (length(s) > 0) {
        c = substr(s, 1, 1)
        if (c ~ /[ \t;,&)\047\042]/) break
        v = v c
        s = substr(s, 2)
    }
    return v
}
# True when the line assigns a non-placeholder value to name (case-insensitive). literalOnly: ignore
# values that look like a call, so that "password = readPassword()" is not a finding.
function assigns(low, line, name, literalOnly,   pos, rest, off, after, v) {
    off = 0
    rest = low
    while ((pos = index(rest, name)) > 0) {
        after = substr(line, off + pos + length(name))
        if (after ~ /^[ \t]*=/ && after !~ /^[ \t]*==/) {
            v = valueAfter(after)
            # Code that assigns from a call or an expression is not a literal secret.
            if (!placeholder(v) && !(literalOnly && v ~ /[(]/)) return 1
        }
        off += pos + length(name) - 1
        rest = substr(low, off + 1)
    }
    return 0
}
/^\+\+\+ / {
    file = $2
    sub(/^b\//, "", file)
    skip = (file ~ /(^|\/)\.env\.example$/ || file ~ /\.md$/ || file ~ /^seekfolio-api\/src\/test\// || file ~ /^tools\/(secret-scan|test-hooks)\.sh$/)
    next
}
/^@@ / {
    split($3, h, ",")
    lineno = substr(h[1], 2) + 0
    next
}
/^\+/ {
    text = substr($0, 2)
    n = lineno++
    if (skip || index(text, "secret-scan:allow") > 0) next
    low = tolower(text)
    if (assigns(low, text, "hunter_api_key", 0)) print file ":" n ": HUNTER_API_KEY has a value"
    if (assigns(low, text, "seekfolio_db_password", 0)) print file ":" n ": SEEKFOLIO_DB_PASSWORD has a value"
    if (assigns(low, text, "password", 1)) print file ":" n ": a password is assigned a literal"
    if (index(text, "-----BEGIN ") > 0 && index(text, "PRIVATE KEY-----") > 0) print file ":" n ": private key"
    if (match(text, /AKIA[0-9A-Z]+/) && RLENGTH >= 20) print file ":" n ": AWS access key id"
}
')"

if [ -n "$findings" ]; then
    echo "secret-scan: possible secrets in the staged changes (values are not shown):" >&2
    echo "$findings" | sed 's/^/  /' >&2
    echo "secret-scan: remove them, or end a deliberate look-alike line with: secret-scan:allow" >&2
    status=1
fi

exit "$status"
