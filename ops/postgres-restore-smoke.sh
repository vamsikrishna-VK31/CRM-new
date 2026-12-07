#!/usr/bin/env bash
# Starts and destroys its own PostgreSQL cluster. Do not run with business data.
set -euo pipefail
umask 077
root="$(cd "$(dirname "$0")/.." && pwd)"
[[ ( $# == 1 || $# == 2 ) && -f $1 ]] ||
  { echo 'Usage: postgres-restore-smoke.sh PATH_TO_CRM_JAR [PATH_TO_PREVIOUS_CRM_JAR]' >&2; exit 2; }
jar="$(realpath "$1")"
previous_jar=''
if [[ $# == 2 ]]; then
  [[ -f $2 ]] || { echo 'Previous CRM JAR does not exist.' >&2; exit 2; }
  previous_jar="$(realpath "$2")"
  [[ $previous_jar != "$jar" ]] || { echo 'Use two different JARs to rehearse a migration.' >&2; exit 2; }
fi
for tool in initdb pg_ctl createdb psql pg_dump pg_restore java curl python3 openssl; do
  command -v "$tool" >/dev/null || { echo "Missing required executable: $tool" >&2; exit 1; }
done
work="$(mktemp -d)"
port=55447 api_port=18084 source=crm_rehearsal_source target=crm_rehearsal_target role=crmrestore
api=''
stop_api(){
  if [[ -n $api ]]; then kill "$api" 2>/dev/null || true; wait "$api" 2>/dev/null || true; api=''; fi
}
cleanup(){
  stop_api
  if [[ -f $work/data/postmaster.pid ]]; then pg_ctl -D "$work/data" -m fast -w stop >/dev/null 2>&1 || true; fi
  rm -rf -- "$work"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
export CRM_ADMIN_USERNAME=admin CRM_DB_USERNAME="$role" CRM_DB_PASSWORD="$(openssl rand -hex 24)"
export CRM_ADMIN_PASSWORD="$(openssl rand -hex 24)" CRM_JWT_SECRET="$(openssl rand -hex 32)"
export CRM_REHEARSAL_ROLE_PASSWORD="$(openssl rand -hex 24)"
export CRM_REHEARSAL_PGPASS="$work/pgpass" CRM_SMOKE_DISPOSABLE=1
printf '%s\n' "$CRM_DB_PASSWORD" > "$work/init-pass"
printf '127.0.0.1:%s:%s:%s:%s\n' "$port" "$source" "$role" "$CRM_DB_PASSWORD" > "$CRM_REHEARSAL_PGPASS"
printf '127.0.0.1:%s:%s:%s:%s\n' "$port" "$target" "$role" "$CRM_DB_PASSWORD" >> "$CRM_REHEARSAL_PGPASS"
initdb -D "$work/data" -U "$role" -A scram-sha-256 --pwfile="$work/init-pass" --encoding=UTF8 --locale=C > "$work/init.log" 2>&1 || { cat "$work/init.log"; exit 1; }
pg_ctl -D "$work/data" -l "$work/postgres.log" -o "-h 127.0.0.1 -p $port -c unix_socket_directories=" -w start || { cat "$work/postgres.log"; exit 1; }
for db in "$source" "$target"; do
  env -i PATH="$PATH" PGPASSWORD="$CRM_DB_PASSWORD" createdb -h 127.0.0.1 -p "$port" -U "$role" -w "$db"
done
start_api(){
  local database="$1" runtime_jar="${2:-$jar}"
  : > "$work/api.log"
  (cd "$work"; exec env -i PATH="$PATH" HOME="$work" CRM_ADMIN_USERNAME="$CRM_ADMIN_USERNAME" \
    CRM_ADMIN_PASSWORD="$CRM_ADMIN_PASSWORD" CRM_JWT_SECRET="$CRM_JWT_SECRET" \
    CRM_DB_USERNAME="$CRM_DB_USERNAME" CRM_DB_PASSWORD="$CRM_DB_PASSWORD" \
    CRM_NOTIFICATION_SANDBOX_ENABLED=true CRM_PAYMENT_SANDBOX_ENABLED=true \
    CRM_DB_URL="jdbc:postgresql://127.0.0.1:$port/$database" java -jar "$runtime_jar" \
    --spring.profiles.active=postgres --server.address=127.0.0.1 --server.port="$api_port" \
    --crm.workflow.initial-delay-ms=1500 --crm.workflow.delay-ms=1200) > "$work/api.log" 2>&1 &
  api=$!
  for ((i=0;i<60;i++)); do
    kill -0 "$api" 2>/dev/null || break
    if grep -q "Tomcat started on port $api_port" "$work/api.log" &&
       curl -fsS --noproxy '*' "http://127.0.0.1:$api_port/actuator/health/readiness" | grep -q '"status":"UP"'; then return 0; fi
    sleep 1
  done
  printf 'Synthetic CRM instance did not become healthy.\n' >&2
  exit 1
}
start_api "$source" "${previous_jar:-$jar}"
python3 "$root/ops/postgres-restore-smoke.py" seed "$api_port"
if [[ -n $previous_jar ]]; then
  stop_api
  start_api "$source"
  python3 "$root/ops/postgres-restore-smoke.py" verify-base "$api_port"
  echo 'Populated previous release migrated and reconciled successfully.'
fi
python3 "$root/ops/postgres-restore-smoke.py" seed-features "$api_port"
stop_api
bash "$root/ops/verify-postgres-restore.sh" "$port" "$source" "$target" "$role"
if bash "$root/ops/verify-postgres-restore.sh" "$port" "$source" "$target" "$role" > "$work/nonempty.log" 2>&1; then
  echo 'Restore did not reject its populated target.' >&2; exit 1
fi
grep -F 'Refusing to restore to a target with existing objects' "$work/nonempty.log"
start_api "$target"
python3 "$root/ops/postgres-restore-smoke.py" verify "$api_port"
