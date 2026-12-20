#!/usr/bin/env bash
#
# Finds a working Docker socket for Testcontainers and prints the exports that
# point it there. Used by `make verify` as: eval "$(tools/docker-env.sh)".
#
# Testcontainers does not read Docker CLI contexts: it honours DOCKER_HOST, else
# falls back to /var/run/docker.sock, which Rancher Desktop, Colima and Lima do
# not create. So a plain `docker ps` can work while the integration tests fail.
#
# A candidate counts only if its socket file exists AND `docker info` answers
# over it. Candidates, in order:
#   1. DOCKER_HOST, if already set        2. /var/run/docker.sock
#   3. ~/.rd/docker.sock (Rancher Desktop) 4. ~/.docker/run/docker.sock (Docker Desktop)
#   5. ~/.colima/default/docker.sock      6. ~/.lima/docker/sock/docker.sock
#
# Override: set DOCKER_HOST to a working socket and it is used as-is (it is
# tried first). TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE is exported as
# /var/run/docker.sock, the path of the socket inside the runtime's VM, which is
# what the Ryuk reaper container must bind-mount; the host path fails to mount.
# (TESTCONTAINERS_HOST_OVERRIDE was tested and is not needed.)

set -euo pipefail

candidates=()
if [ -n "${DOCKER_HOST:-}" ]; then
    candidates+=("$DOCKER_HOST")
fi
candidates+=(
    "unix:///var/run/docker.sock"
    "unix://$HOME/.rd/docker.sock"
    "unix://$HOME/.docker/run/docker.sock"
    "unix://$HOME/.colima/default/docker.sock"
    "unix://$HOME/.lima/docker/sock/docker.sock"
)

for candidate in "${candidates[@]}"; do
    case "$candidate" in
        unix://*) [ -S "${candidate#unix://}" ] || continue ;;
    esac
    if docker -H "$candidate" info >/dev/null 2>&1; then
        printf 'export DOCKER_HOST=%q\n' "$candidate"
        echo 'export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock'
        exit 0
    fi
done

{
    echo "docker-env: no working Docker socket found. Tried, in order:"
    printf '  %s\n' "${candidates[@]}"
    echo "Start a runtime (Docker Desktop, Rancher Desktop, Colima: 'colima start')"
    echo "or set DOCKER_HOST to a socket that answers 'docker -H \$DOCKER_HOST info'."
} >&2
exit 1
