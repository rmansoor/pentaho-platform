#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-999: an upgrade from the baseline server (helix-rebrand d1897936d4) to this build, with saved connections of the
# built-in types, end to end.
#
#   1. the baseline server starts, and gets one connection of each kind below (data-access's JDBC connection API);
#      Sales tests ok on it
#   2. this build's server gets the baseline's repository (pentaho-solutions/system/jackrabbit, data/hsqldb) and the
#      postgresql and snowflake connector plugins (helix-connectors' latest green main builds, unsigned), then starts
#   3. the upgrade report (/api/connectors/v1/upgrade-report) and system/logs/connections-upgrade.txt say:
#        Sales     POSTGRESQL                                     -> upgraded to postgresql, and it works (tables)
#        Guarded   POSTGRESQL with sslfactory (a security option) -> needs an administrator, left as it is; using it
#                                                                    says why
#        Lake      SNOWFLAKEHV                                    -> upgraded to snowflake (no account: not opened)
#        Shop      MYSQL                                          -> connector not installed: mysql
#        Erp       ORACLE                                         -> no connector replaces ORACLE yet
#        Local     HYPERSONIC (the platform's own kind)           -> unchanged, and not in the report
#   4. one audit line per change; Sales' password is nowhere in the server's logs or the report
#   5. a second start changes nothing: no new audit line
#   6. WEB-INF/lib holds no JDBC driver for customer data (check-drivers.py)
#
#   ci-connections-upgrade.sh <baseline zip> <this build's zip> <work folder> <connector packages folder> [<plugins folder>]
#
# <plugins folder>: plugin zips unzipped into this build's pentaho-solutions/system before its start (the Studio
# plugins helix-e2e's @smoke tests need). PENTAHO_UPGRADE_PREPARE: a command run with this build's server folder before
# its start (the e2e suite's prepare-server.sh). SAMPLES_PACKAGES: a folder of samples-*.hpk (ci-sample-packages.sh)
# installed on this build's server, as an administrator updating would: since #657 (CWBA-1124) the business samples
# (the Retail model the @smoke tests use) come only with them; the baseline's samples content is adopted. PENTAHO_UPGRADE_KEEP=1: this build's server stays up after the checks
# passed, for the @smoke tests that follow (the workflow stops it).
#
# The test PostgreSQL runs in Docker with TLS on (the postgresql connector asks for sslmode=require by default).
# Ports: PENTAHO_E2E_PORT (8080), PENTAHO_E2E_SHUTDOWN_PORT (8005), PENTAHO_E2E_PG_PORT (15433).
set -uo pipefail

BASELINE_ZIP=$1
NEW_ZIP=$2
WORK=$3
PACKAGES=$4
PLUGINS=${5:-}
HERE=$(cd "$(dirname "$0")" && pwd)
PORT=${PENTAHO_E2E_PORT:-8080}
SHUTDOWN_PORT=${PENTAHO_E2E_SHUTDOWN_PORT:-8005}
PG_PORT=${PENTAHO_E2E_PG_PORT:-15433}
TIMEOUT=${PENTAHO_E2E_TIMEOUT:-900}
BASE="http://localhost:$PORT/pentaho"
PG_NAME=helix-upgrade-pg
# a fresh password each run; step 4 looks for it in the logs and the report
PASSWORD="up-$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')"

fail() { echo "::error title=Connections upgrade::$*"; exit 1; }
step() { echo; echo "== $*"; }

rm -rf "$WORK" && mkdir -p "$WORK/baseline" "$WORK/new" || fail "cannot create $WORK"
WORK=$(cd "$WORK" && pwd)
# helix-plugins.sh runs in the server folder: every path it gets must be absolute
absolute() { [ -z "$1" ] && return 0; ( cd "$(dirname "$1")" && printf '%s/%s' "$(pwd)" "$(basename "$1")" ); }
BASELINE_ZIP=$(absolute "$BASELINE_ZIP") || fail "no baseline zip"
NEW_ZIP=$(absolute "$NEW_ZIP") || fail "no zip of this build"
PACKAGES=$(cd "$PACKAGES" && pwd) || fail "no packages folder $PACKAGES"
[ -z "$PLUGINS" ] || PLUGINS=$(cd "$PLUGINS" && pwd) || fail "no plugins folder"

# --- the test PostgreSQL, with TLS ----------------------------------------------------------------------------------
step "the test PostgreSQL on port $PG_PORT, with TLS"
docker rm -f "$PG_NAME" >/dev/null 2>&1
docker run -d --name "$PG_NAME" -p "127.0.0.1:$PG_PORT:5432" -e POSTGRES_DB=kit -e POSTGRES_USER=kit \
  -e POSTGRES_PASSWORD="$PASSWORD" postgres:16 -c ssl=on -c ssl_cert_file=/etc/ssl/certs/ssl-cert-snakeoil.pem \
  -c ssl_key_file=/etc/ssl/private/ssl-cert-snakeoil.key >/dev/null || fail "cannot start PostgreSQL"
for (( i = 0; i < 60; i++ )); do docker exec "$PG_NAME" pg_isready -U kit -d kit >/dev/null 2>&1 && break; sleep 2; done
docker exec "$PG_NAME" psql -U kit -d kit -c "CREATE TABLE upgrade_check (id int primary key, name text); INSERT INTO upgrade_check VALUES (1, 'one');" \
  >/dev/null || fail "cannot load the PostgreSQL fixture"

# --- server control -------------------------------------------------------------------------------------------------
export JAVA_XMS=1024m JAVA_XMX=${JAVA_XMX:-4096m}
SRV=""
running=""
stop() {
  if [ -n "$running" ]; then
    ( cd "$SRV" && ./stop-pentaho.sh >/dev/null 2>&1 )
    for (( i = 0; i < 120; i += 2 )); do
      (exec 3<>"/dev/tcp/localhost/$PORT") 2>/dev/null || { running=""; break; }
      sleep 2
    done
    [ -z "$running" ] || echo "::warning::the server still answers on port $PORT 120s after stop-pentaho.sh"
  fi
  return 0
}
kept=""
cleanup() { [ -n "$kept" ] || stop; docker rm -f "$PG_NAME" >/dev/null 2>&1; }
trap cleanup EXIT

prepare() {  # <zip> <folder>: unzip and move to this test's ports
  unzip -q "$1" -d "$2" || fail "cannot unzip $1"
  SRV="$2/pentaho-server"
  sed -i.bak -e "s/port=\"8080\"/port=\"$PORT\"/" -e "s/port=\"8005\"/port=\"$SHUTDOWN_PORT\"/" "$SRV/tomcat/conf/server.xml"
  sed -i.bak -e "s#localhost:8080#localhost:$PORT#g" "$SRV/pentaho-solutions/system/server.properties"
}

start() {
  local logs="$SRV/tomcat/logs"
  : > "$logs/catalina.out" 2>/dev/null
  ( cd "$SRV" && ./start-pentaho.sh >/dev/null ) || fail "start-pentaho.sh failed"
  running=yes
  for (( i = 0; i < TIMEOUT; i += 5 )); do
    if grep -q 'Context \[/pentaho\] startup failed\|One or more listeners failed to start' "$logs/catalina.out" 2>/dev/null; then
      tail -80 "$logs/catalina.out"; fail "the webapp failed to start"
    fi
    if grep -q 'Server startup in' "$logs/catalina.out" 2>/dev/null \
      && grep -qE 'Helix BI Platform started in|The system has finished initializing' "$logs/pentaho.log" 2>/dev/null; then
      return 0
    fi
    sleep 5
  done
  tail -80 "$logs/catalina.out" 2>/dev/null; tail -80 "$logs/pentaho.log" 2>/dev/null
  fail "the server did not finish starting within ${TIMEOUT}s"
}

get() { curl -sS --fail -u admin:password -H 'Accept: application/json' "$BASE/$1"; }
legacy() {  # <name> <type name> <type> <host> <port> <database> [<extra options JSON>]
  local opts=${7:-}
  [ -n "$opts" ] || opts='{}'
  printf '{"name":"%s","databaseType":{"name":"%s","shortName":"%s"},"accessType":"NATIVE",' "$1" "$2" "$3"
  printf '"hostname":"%s","databasePort":"%s","databaseName":"%s","username":"kit","password":"%s",' "$4" "$5" "$6" "$PASSWORD"
  printf '"attributes":{},"extraOptions":%s}' "$opts"
}
save() {  # <name> <json>
  local code
  code=$(curl -sS -o "$WORK/put.out" -w '%{http_code}' -u admin:password -H 'Content-Type: application/json' -X PUT \
    "$BASE/plugin/data-access/api/datasource/jdbc/connection/$1" -d "$2")
  [ "$code" = 204 ] || [ "$code" = 200 ] || fail "saving $1 on the baseline answered $code: $(cat "$WORK/put.out")"
}
tables() { curl -sS -o "$WORK/tables.out" -w '%{http_code}' -u admin:password -H 'Accept: application/json' \
  "$BASE/plugin/data-access/api/v2/connections/$1/tables"; }

# --- 1. the baseline --------------------------------------------------------------------------------------------------
step "1. the baseline server, with connections of built-in types"
prepare "$BASELINE_ZIP" "$WORK/baseline"
BASELINE="$SRV"
start
save Sales "$(legacy Sales PostgreSQL POSTGRESQL 127.0.0.1 "$PG_PORT" kit '{"POSTGRESQL.ApplicationName":"upgrade-check"}')"
save Guarded "$(legacy Guarded PostgreSQL POSTGRESQL 127.0.0.1 "$PG_PORT" kit '{"POSTGRESQL.sslfactory":"org.postgresql.ssl.NonValidatingFactory"}')"
save Lake "$(legacy Lake Snowflake SNOWFLAKEHV acct.snowflakecomputing.com 443 lake)"
save Shop "$(legacy Shop MySQL MYSQL 127.0.0.1 3306 shop)"
save Erp "$(legacy Erp Oracle ORACLE 127.0.0.1 1521 erp)"
save Local "$(legacy Local Hypersonic HYPERSONIC localhost 9001 local)"
code=$(tables Sales)
[ "$code" = 200 ] && grep -qi upgrade_check "$WORK/tables.out" \
  || fail "Sales doesn't work on the baseline ($code): $(head -c 400 "$WORK/tables.out")"
echo "Sales works on the baseline"
stop

# --- 2. this build, with the baseline's repository and the connectors --------------------------------------------------
step "2. this build, with the baseline's repository and the postgresql and snowflake connectors"
prepare "$NEW_ZIP" "$WORK/new"
rm -rf "$SRV/pentaho-solutions/system/jackrabbit" "$SRV/data/hsqldb"
cp -R "$BASELINE/pentaho-solutions/system/jackrabbit" "$SRV/pentaho-solutions/system/" || fail "cannot copy the repository"
cp -R "$BASELINE/data/hsqldb" "$SRV/data/" || fail "cannot copy the HSQLDB data"
printf '# the upgrade test only: helix-connectors CI packages are not signed\nallow-unsigned=true\n' \
  > "$SRV/pentaho-solutions/system/.plugin-manager/plugin-manager.properties" || fail "cannot write plugin-manager.properties"
for id in postgresql snowflake; do
  hpk=$(ls "$PACKAGES"/connector-"$id"-*.hpk 2>/dev/null | head -1)
  [ -n "$hpk" ] || fail "no connector-$id package in $PACKAGES"
  out=$("$SRV/helix-plugins.sh" install --yes "$hpk" 2>&1); code=$?
  [ "$code" = 3 ] || { echo "$out"; fail "installing $hpk exited $code, not 3 (staged)"; }
done
# the business samples come only as samples packages since #657 (CWBA-1124): the @smoke tests need Retail's model
SAMPLE_IDS=()
if [ -n "${SAMPLES_PACKAGES:-}" ]; then
  case "$SAMPLES_PACKAGES" in /*) ;; *) SAMPLES_PACKAGES="$PWD/$SAMPLES_PACKAGES" ;; esac
  compgen -G "$SAMPLES_PACKAGES/samples-*.hpk" >/dev/null || fail "no samples-*.hpk in $SAMPLES_PACKAGES"
  for hpk in "$SAMPLES_PACKAGES"/samples-*.hpk; do
    out=$("$SRV/helix-plugins.sh" install --yes "$hpk" 2>&1); code=$?
    [ "$code" = 3 ] || { echo "$out"; fail "installing $hpk exited $code, not 3 (staged)"; }
    id=$(basename "$hpk"); SAMPLE_IDS+=( "${id%-[0-9]*.hpk}" )
  done
fi
if [ -n "$PLUGINS" ]; then
  for z in "$PLUGINS"/*.zip; do
    [ -e "$z" ] || continue
    echo "Plugin: $(basename "$z")"
    unzip -q -o "$z" -d "$SRV/pentaho-solutions/system" || fail "cannot unzip $z"
  done
fi
if [ -n "${PENTAHO_UPGRADE_PREPARE:-}" ]; then
  $PENTAHO_UPGRADE_PREPARE "$SRV" || fail "PENTAHO_UPGRADE_PREPARE ($PENTAHO_UPGRADE_PREPARE) failed"
fi
start
# the samples packages' import (it adopts the baseline's samples) runs in the background after the start;
# wait for it here, before a check stops the server in the middle of it (step 5) and before the @smoke tests use them
for id in ${SAMPLE_IDS[@]+"${SAMPLE_IDS[@]}"}; do
  line=""
  for (( i = 0; i < 300; i += 2 )); do
    line=$(grep -h -E "Samples package $id [^ ]+: (imported=|stopped|will be tried again)" "$SRV"/tomcat/logs/pentaho.log* 2>/dev/null | tail -1 || true)
    [ -z "$line" ] || break
    sleep 2
  done
  case "$line" in
    *"imported="*) echo "Samples: ${line#*Samples package }" ;;
    "") fail "the samples package $id wasn't imported within 300s (no line from the importer in pentaho.log)" ;;
    *) fail "the samples package $id failed: ${line#*Samples package }" ;;
  esac
done

# --- 3. the report ----------------------------------------------------------------------------------------------------
step "3. the upgrade report"
report=$(get api/connectors/v1/upgrade-report) || fail "the upgrade report didn't answer"
echo "$report" | jq .
result() { jq -r --arg n "$1" '.connections[] | select(.name == $n) | .result' <<< "$report"; }
[ "$(result Sales)" = upgraded ] || fail "Sales: $(result Sales), not upgraded"
[ "$(result Lake)" = upgraded ] || fail "Lake: $(result Lake), not upgraded"
[ "$(result Guarded)" = needs-administrator ] || fail "Guarded: $(result Guarded), not needs-administrator"
[ "$(result Shop)" = connector-not-installed ] || fail "Shop: $(result Shop), not connector-not-installed"
[ "$(result Erp)" = no-connector ] || fail "Erp: $(result Erp), not no-connector"
[ -z "$(result Local)" ] || fail "Local (HYPERSONIC) is in the report: $(result Local)"
jq -e '.connections[] | select(.name == "Guarded") | .detail | test("sslfactory")' <<< "$report" >/dev/null \
  || fail "Guarded's report doesn't name sslfactory"
FILE="$SRV/pentaho-solutions/system/logs/connections-upgrade.txt"
[ -f "$FILE" ] || fail "no $FILE"
cat "$FILE"
grep -q 'Sales (POSTGRESQL): upgraded to connector postgresql' "$FILE" || fail "the report file doesn't say Sales was upgraded"

step "3b. the connections"
code=$(tables Sales)
[ "$code" = 200 ] && grep -qi upgrade_check "$WORK/tables.out" \
  || fail "Sales doesn't work after the upgrade ($code): $(head -c 400 "$WORK/tables.out")"
echo "Sales works through the postgresql connector"
code=$(tables Guarded)
[ "$code" != 200 ] || fail "Guarded works, but it should wait for an administrator"
grep -q "wasn't moved to one: needs an administrator: sslfactory" "$WORK/tables.out" \
  || fail "Guarded failed ($code), but the answer doesn't say why: $(head -c 300 "$WORK/tables.out")"
local_type=$(get plugin/data-access/api/datasource/jdbc/connection/Local | jq -r .databaseType.shortName)
[ "$local_type" = HYPERSONIC ] || fail "Local's type changed to $local_type"
conn=$(get plugin/data-access/api/datasource/jdbc/connection/Sales) || fail "cannot read Sales"
[ "$(jq -r .databaseType.shortName <<< "$conn")" = CONNECTOR_POSTGRESQL ] || fail "Sales' type: $(jq -c .databaseType <<< "$conn")"

# --- 4. audit, and no password anywhere ---------------------------------------------------------------------------------
step "4. audit lines, and no password in logs or the report"
LOGS="$SRV/tomcat/logs"
lines=$(grep -h 'action=connection-upgrade' "$LOGS"/*.log "$LOGS"/catalina.out 2>/dev/null | sort -u | wc -l)
echo "$lines audit line(s)"
[ "$lines" -ge 4 ] || fail "expected an audit line for each of Sales, Lake, Guarded and Shop; found $lines"
grep -rlF "$PASSWORD" "$LOGS" "$FILE" && fail "the test password is in the logs or the report"
echo "the password is in no log"

# --- 5. a second start changes nothing ------------------------------------------------------------------------------------
step "5. a second start changes nothing"
# only what pentaho.log gets from the second start on (start() empties catalina.out)
from=$(( $(wc -l < "$LOGS/pentaho.log") + 1 ))
stop
start
new=$(tail -n +"$from" "$LOGS/pentaho.log" | grep -c 'action=connection-upgrade')
[ "$new" = 0 ] || fail "the second start wrote $new new audit line(s)"
echo "the second start wrote no audit line"
code=$(tables Sales)
[ "$code" = 200 ] || fail "Sales doesn't work after the second start ($code)"

# --- 6. no customer-data driver in the web application ------------------------------------------------------------------
step "6. no JDBC driver for customer data in the zip"
python3 "$HERE/check-drivers.py" "$NEW_ZIP" || fail "the zip has a JDBC driver for customer data"

echo
echo "Connections upgrade: all checks passed"
if [ "${PENTAHO_UPGRADE_KEEP:-}" = 1 ]; then
  # the PostgreSQL stays too: the @smoke tests run on this upgraded server as it is
  kept=yes
  trap - EXIT
  echo "the upgraded server stays up on port $PORT for the @smoke tests"
fi
