#!/bin/bash
# One-time database setup (docs/deployment/infra-setup.md section 5): run the migrations, create the two
# roles, grant them, load the demo jobs. Safe to run again; a second run gives both roles new passwords.
#
# Needs the image (docker build -t seekfolio-api .) and psql. Asks for the OWNER connection string, which is
# not stored. The role passwords are written to .env.neon (git-ignored, readable by you only).
set -euo pipefail
cd "$(dirname "$0")/.."

if [ -z "${OWNER_URL:-}" ]; then
  echo "Paste the Neon OWNER connection string (connection pooling OFF), then press Return. It stays hidden."
  read -rs OWNER_URL
  echo
fi
case "$OWNER_URL" in postgres://*|postgresql://*) ;; *) echo "That is not a postgresql:// connection string." >&2; exit 1 ;; esac
case "$OWNER_URL" in *-pooler.*) echo "That is the pooled string. Turn 'Connection pooling' off and copy again." >&2; exit 1 ;; esac

rest=${OWNER_URL#*://}
creds=${rest%@*}
hostdb=${rest##*@}
query=""
case "$hostdb" in *\?*) query=${hostdb#*\?}; hostdb=${hostdb%%\?*} ;; esac
host=${hostdb%%/*}
db=${hostdb#*/}
sslmode=require
case "&$query" in *"&sslmode="*) sslmode=${query#*sslmode=}; sslmode=${sslmode%%&*} ;; esac

export PGHOST=${host%%:*} PGDATABASE=$db PGSSLMODE=$sslmode PGUSER=${creds%%:*} PGPASSWORD=${creds#*:}
case "$host" in *:*) export PGPORT=${host##*:} ;; esac
psql_() { psql -X -q -v ON_ERROR_STOP=1 "$@"; }
psql_ -c 'select 1' > /dev/null

echo "1/4 migrations (the app applies them as it starts)"
export SPRING_DATASOURCE_URL="jdbc:postgresql://${APP_DB_HOST:-$host}/$db?sslmode=$sslmode"
export SPRING_DATASOURCE_USERNAME=$PGUSER SPRING_DATASOURCE_PASSWORD=$PGPASSWORD
name=seekfolio-migrate
docker rm -f $name > /dev/null 2>&1 || true
trap 'docker rm -f $name > /dev/null 2>&1 || true' EXIT
docker run -d --name $name -e SPRING_DATASOURCE_URL -e SPRING_DATASOURCE_USERNAME -e SPRING_DATASOURCE_PASSWORD \
  -e SEEKFOLIO_CRAWL_EMERGENCY_ENABLED=false seekfolio-api > /dev/null
started=0
for _ in $(seq 1 90); do
  logs=$(docker logs $name 2>&1)
  case "$logs" in *"Started SeekfolioApiApplication"*) started=1; break ;; esac
  [ "$(docker inspect -f '{{.State.Running}}' $name)" = true ] || break
  sleep 2
done
[ $started = 1 ] || { docker logs $name 2>&1 | tail -20 >&2; echo "The app did not start." >&2; exit 1; }
docker rm -f $name > /dev/null

echo "2/4 roles"
api_password=$(openssl rand -hex 24)
crawl_password=$(openssl rand -hex 24)
umask 077
# Written before the roles change, so a password is never set without being recorded.
cat > .env.neon <<EOF
# For Render. SPRING_DATASOURCE_URL=jdbc:postgresql://$host/$db?sslmode=require
SEEKFOLIO_DB_USER=seekfolio_api
SEEKFOLIO_DB_PASSWORD=$api_password
# Laptop only. Never put these on Render.
SEEKFOLIO_CRAWL_DB_USER=seekfolio_crawl
SEEKFOLIO_CRAWL_DB_PASSWORD=$crawl_password
EOF
chmod 600 .env.neon
# Passwords go in on standard input, never on a command line.
psql_ <<EOF
select 'create role seekfolio_api login' where not exists (select from pg_roles where rolname = 'seekfolio_api') \gexec
select 'create role seekfolio_crawl login' where not exists (select from pg_roles where rolname = 'seekfolio_crawl') \gexec
alter role seekfolio_api password '$api_password';
alter role seekfolio_crawl password '$crawl_password';
EOF

echo "3/4 grants"
# These are the grants of a NEW database. An existing one keeps whatever it was given when it was first set
# up, so narrowing an existing one is a revoke the owner runs by hand.
#
# seekfolio_api reads everything: it serves the site, so every table is its business.
#
# seekfolio_crawl reads only the tables a crawl touches. It used to get "select on all tables", which
# included users and login_tokens (email addresses, and the IP address that asked for a sign-in link),
# sessions, fit_rules and applications — none of which a crawl ever reads. flyway_schema_history is in the
# list because every process, a crawl included, validates the migrations as it starts.
psql_ <<'EOF'
grant usage on schema public to seekfolio_api, seekfolio_crawl;
grant select on all tables in schema public to seekfolio_api;
grant select on
  job, job_raw, board, crawl_status, crawl_board_success, board_probe_miss, crawl_request, crawl_request_board,
  flyway_schema_history
  to seekfolio_crawl;
grant insert, update, delete on
  users, user_identities, login_tokens, sessions, profiles, resumes, consents, fit_rules, saved_jobs, applications,
  saved_searches, alert_log, crawl_request, crawl_request_board, job_signal
  to seekfolio_api;
grant insert, update, delete on
  job, job_raw, board, crawl_status, crawl_board_success, board_probe_miss, crawl_request, crawl_request_board
  to seekfolio_crawl;
grant usage, select on all sequences in schema public to seekfolio_api, seekfolio_crawl;
EOF

echo "4/4 demo jobs"
psql_ -f seekfolio-api/src/main/resources/db/demo/demo-jobs.sql > /dev/null
psql_ -f seekfolio-api/src/main/resources/db/demo/demo-engineer-jobs.sql > /dev/null
echo "Done. $(psql_ -Atc 'select count(*) from job') jobs in the database. Role passwords are in .env.neon"
