#!/usr/bin/env bash
#
# Tests the pre-commit hook end to end: for each case it builds a throwaway git repository, installs
# the REAL hook and secret scan into it, stages something, runs `git commit`, and checks whether the
# commit was refused. Run by `make check`, so the gate on commits is itself checked before every one.
#
# The fake secrets are assembled from pieces at run time so that this file contains none of them
# (the scan would otherwise refuse to let it be committed).

set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/.." && pwd)"

# When this runs inside a git hook the environment points git at the real repository.
for var in $(git rev-parse --local-env-vars); do
    unset "$var"
done
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null
export SEEKFOLIO_SECRET_SCAN=builtin

WORK="$(mktemp -d "${TMPDIR:-/tmp}/seekfolio-hooks-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

passed=0
failed=0
case_no=0

# A fresh repository holding the real hook, the real scan and a stub `make check` that leaves a mark.
fresh_repo() {
    case_no=$((case_no + 1))
    R="$WORK/repo$case_no"
    mkdir -p "$R/tools"
    git -C "$R" init -q
    cp "$REPO/tools/pre-commit" "$REPO/tools/secret-scan.sh" "$R/tools/"
    printf 'check:\n\t@touch check-ran\n' > "$R/Makefile"
    cp "$R/tools/pre-commit" "$R/.git/hooks/pre-commit"
    chmod +x "$R/.git/hooks/pre-commit" "$R/tools/secret-scan.sh"
    git -C "$R" add tools Makefile
    git -C "$R" -c user.name=t -c user.email=t@t commit -q --no-verify -m base
    rm -f "$R/check-ran"
}

# commit_status <file> <content>: stage the file and try to commit; sets $out and returns git's status.
commit_status() {
    mkdir -p "$(dirname "$R/$1")"
    printf '%s\n' "$2" > "$R/$1"
    git -C "$R" add -f "$1"
    set +e
    out="$(git -C "$R" -c user.name=t -c user.email=t@t commit -q -m case 2>&1)"
    local status=$?
    set -e
    return $status
}

expect_refused() { # name file content
    fresh_repo
    if commit_status "$2" "$3"; then
        echo "FAIL  $1: the commit went through"
        failed=$((failed + 1))
        return
    fi
    if [ -e "$R/check-ran" ]; then
        echo "FAIL  $1: refused, but only after the tests ran"
        failed=$((failed + 1))
    elif printf '%s' "$out" | grep -q -F -e "$3"; then
        echo "FAIL  $1: the refusal message shows the secret"
        failed=$((failed + 1))
    else
        echo "ok    $1"
        passed=$((passed + 1))
    fi
}

expect_allowed() { # name file content
    fresh_repo
    if commit_status "$2" "$3" && [ -e "$R/check-ran" ]; then
        echo "ok    $1"
        passed=$((passed + 1))
    else
        echo "FAIL  $1: the commit was refused or the tests did not run"
        printf '%s\n' "$out" | sed 's/^/      /'
        failed=$((failed + 1))
    fi
}

KEY="hk_live_$(printf 'a1b2c3d4e5f6')"
PW="pw$(printf 'Zx9qLm27')"
AWS="AKIA$(printf 'IOSFODNN7EXAMPLE')"
PEM="-----BEGIN RSA PRIVATE ""KEY-----"

expect_allowed "a clean file is committed and the tests run" src/App.java "class App { int answer = 42; }"
expect_refused "a Hunter key with a value" config.sh "HUNTER_API_KEY=$KEY"
expect_refused "a quoted Hunter key with a value" config.sh "HUNTER_API_KEY='$KEY'"
expect_refused "a spaced Hunter assignment" config.sh "export hunter_api_key = \"$KEY\""
expect_refused "a database password with a value" run.sh "SEEKFOLIO_DB_PASSWORD='$PW'"
expect_refused "a password in a connection string" app.properties "url=jdbc:postgresql://db/x?user=u&password=$PW&ssl=true"
expect_refused "a password property" app.properties "spring.datasource.password=$PW"
expect_refused "a private key" key.pem "$PEM"
expect_refused "an AWS access key id" aws.txt "id: $AWS"

expect_allowed "empty values (.env.example as it ships)" .env.example "$(cat "$REPO/.env.example")"
expect_allowed "a template with empty quoted values" template.env "HUNTER_API_KEY=''
SEEKFOLIO_DB_PASSWORD=\"\""
expect_allowed "placeholders" template.env "HUNTER_API_KEY=<your key here>
SEEKFOLIO_DB_PASSWORD=\${SEEKFOLIO_DB_PASSWORD}
password=changeme"
expect_allowed "a Spring placeholder" application.yml "password: \${SEEKFOLIO_DB_PASSWORD:}
hunter-api-key: \${HUNTER_API_KEY:}"
expect_allowed "code that merely reads a password" Auth.java "if (password == null) { password = readPassword(); }"
expect_allowed "documentation of the names in a README" README.md "SEEKFOLIO_DB_PASSWORD='$PW'
HUNTER_API_KEY='$KEY'"
expect_allowed "a deliberate look-alike marked as allowed" fixture.txt "password=$PW  secret-scan:allow"
expect_allowed "a test source with a fake password" seekfolio-api/src/test/java/T.java "String s = \"password=$PW\";"

expect_refused "a real .env forced into the index" .env "NOTHING=1"

echo "hooks-test: $passed passed, $failed failed"
[ "$failed" -eq 0 ]
