#!/usr/bin/env bash
# Recreate the local development database container on the named volume if it is missing, then
# load a dump from db-backups/ (the newest, or the file given as the first argument).
# Refuses to overwrite a database that already holds jobs unless FORCE=1.
set -euo pipefail
cd "$(dirname "$0")/.."
CONTAINER="${SEEKFOLIO_DB_CONTAINER:-seekfolio-db}"
VOLUME="${SEEKFOLIO_DB_VOLUME:-seekfolio-pgdata}"
PORT="${SEEKFOLIO_DB_PORT:-5433}"
[ -f .env ] && { set -a; . ./.env; set +a; }
PORT="${SEEKFOLIO_DB_PORT:-$PORT}"
: "${SEEKFOLIO_DB_PASSWORD:?set SEEKFOLIO_DB_PASSWORD in .env}"

dump="${1:-$(ls -1t db-backups/seekfolio-*.dump 2>/dev/null | head -n 1 || true)}"
[ -n "$dump" ] && [ -f "$dump" ] || { echo "no dump found: run 'make db-backup' first or pass a file" >&2; exit 1; }

if ! docker inspect "$CONTAINER" > /dev/null 2>&1; then
  docker run -d --name "$CONTAINER" -v "$VOLUME":/var/lib/postgresql/data \
    -e POSTGRES_DB=seekfolio -e POSTGRES_USER=seekfolio -e POSTGRES_PASSWORD="$SEEKFOLIO_DB_PASSWORD" \
    -p "127.0.0.1:$PORT:5432" postgres:17 > /dev/null
elif [ "$(docker inspect -f '{{.State.Running}}' "$CONTAINER")" != "true" ]; then
  docker start "$CONTAINER" > /dev/null
fi
for _ in $(seq 1 60); do docker exec "$CONTAINER" pg_isready -U seekfolio > /dev/null 2>&1 && break; sleep 1; done

existing="$(docker exec "$CONTAINER" psql -U seekfolio -tAc "select count(*) from job" 2>/dev/null || echo 0)"
if [ "${existing:-0}" != "0" ] && [ "${FORCE:-}" != "1" ]; then
  echo "refusing: the database already holds $existing jobs. Re-run with FORCE=1 to overwrite it from $dump" >&2
  exit 1
fi
docker exec -i "$CONTAINER" pg_restore -U seekfolio -d seekfolio --clean --if-exists --no-owner < "$dump"
echo "restored $dump: $(docker exec "$CONTAINER" psql -U seekfolio -tAc 'select count(*) from job') jobs"
