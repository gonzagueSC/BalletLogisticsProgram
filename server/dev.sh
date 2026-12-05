#!/usr/bin/env bash
# Runs PointeHQ on this computer, as in production but with nothing real in it:
#   - its own PostgreSQL under .dev/ (ignored by git), with the studios' database and the key database, a random
#     password, a random master key and a random operator password for /ops (all in .dev/env, readable only by you);
#   - a "demo" studio imported from compat/data-v1 the first time (admin: director / pw);
#   - the server on port 7070 for http://pointehq.local, studios at http://<studio>.pointehq.local, through the Apache
#     vhost that forwards *.pointehq.local to it (each name also needs a line in /etc/hosts).
# BASE_DOMAIN=pointehq.localhost server/dev.sh needs neither: http://pointehq.localhost:7070.
# Stripe stays off (sign-ups closed) unless STRIPE_* are set. Ctrl-C stops the server and the database.
# Start over: delete .dev/ (only this computer's test data is lost).
set -euo pipefail
cd "$(dirname "$0")/.."
DEV=.dev
DB_PORT=54330
mkdir -p "$DEV"

if [ ! -d "$DEV/pgdata" ]; then
	umask 077
	printf 'DEV_DB_PASSWORD=%s\nMASTER_KEY=%s\n' "$(openssl rand -hex 24)" "$(openssl rand -base64 32)" > "$DEV/env"
	. "$DEV/env"
	LC_ALL=en_US.UTF-8 initdb -D "$DEV/pgdata" -U postgres --auth=scram-sha-256 --pwfile=<(echo "$DEV_DB_PASSWORD") > /dev/null
	fresh=1
fi
. "$DEV/env"
if [ -z "${DEV_OPS_PASSWORD:-}" ]; then # the operator page (/ops: reports, errors, recorded emails), added for folders made before it
	(umask 077; printf 'DEV_OPS_PASSWORD=%s\n' "$(openssl rand -hex 12)" >> "$DEV/env")
	. "$DEV/env"
fi

LC_ALL=en_US.UTF-8 pg_ctl -D "$DEV/pgdata" -l "$DEV/postgres.log" -o "-p $DB_PORT -k '' -h 127.0.0.1" -w start > /dev/null
stop () { pg_ctl -D "$DEV/pgdata" -m fast stop > /dev/null 2>&1 || true; }
trap stop EXIT
trap 'exit 130' INT TERM
export PGPASSWORD="$DEV_DB_PASSWORD"
if [ "${fresh:-}" ]; then psql -h 127.0.0.1 -p "$DB_PORT" -U postgres -q -c "create database pointehq" -c "create database pointehq_keys"; fi

export DATABASE_URL="jdbc:postgresql://127.0.0.1:$DB_PORT/pointehq" DATABASE_USER=postgres DATABASE_PASSWORD="$DEV_DB_PASSWORD"
export KEYS_DATABASE_URL="jdbc:postgresql://127.0.0.1:$DB_PORT/pointehq_keys" KEYS_DATABASE_USER=postgres KEYS_DATABASE_PASSWORD="$DEV_DB_PASSWORD"
export MASTER_KEY BASE_DOMAIN="${BASE_DOMAIN:-pointehq.local}" SECURE=false PORT="${PORT:-7070}" OPS_PASSWORD="$DEV_OPS_PASSWORD"

./gradlew -q :server:installDist
LIB="server/build/install/server/lib/*"
if [ "${fresh:-}" ]; then java -Dpointehq.server=true -Djava.awt.headless=true -cp "$LIB" server.Importer compat/data-v1 demo; fi
echo "PointeHQ on port $PORT for http://$BASE_DOMAIN (the demo studio: http://demo.$BASE_DOMAIN, director / pw; operator page: http://$BASE_DOMAIN/ops, password DEV_OPS_PASSWORD in $DEV/env)"
java -Dpointehq.server=true -Djava.awt.headless=true -cp "$LIB" server.ServerMain
