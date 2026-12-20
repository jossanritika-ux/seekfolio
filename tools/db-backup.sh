#!/usr/bin/env bash
# Dump the local development database to db-backups/ on this Mac's own disk (outside the Docker VM,
# which a Rancher Desktop update can recreate, taking its volumes with it).
set -euo pipefail
cd "$(dirname "$0")/.."
CONTAINER="${SEEKFOLIO_DB_CONTAINER:-seekfolio-db}"
KEEP="${SEEKFOLIO_BACKUP_KEEP:-10}"
mkdir -p db-backups
chmod 700 db-backups
file="db-backups/seekfolio-$(date +%Y%m%d-%H%M%S).dump"
tmp="$file.partial"
trap 'rm -f "$tmp"' EXIT
docker exec "$CONTAINER" pg_dump -U seekfolio -Fc seekfolio > "$tmp"
# A dump that cannot be listed is not a backup.
docker exec -i "$CONTAINER" pg_restore -l < "$tmp" > /dev/null
mv "$tmp" "$file"
chmod 600 "$file"
# Keep only the newest $KEEP dumps.
ls -1t db-backups/seekfolio-*.dump | tail -n +"$((KEEP + 1))" | while read -r old; do rm -f "$old"; done
echo "backup written: $file ($(wc -c < "$file" | tr -d ' ') bytes)"
