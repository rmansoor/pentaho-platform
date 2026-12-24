#!/bin/bash
# CWBA-591: the Plugin Manager end to end on a fresh Pentaho Server CE, headless, with the zip's own command line
# (helix-plugins.sh, CWBA-564) and the Plugin Manager API:
#
#   1. install a test plugin (1.0.0)            -> it loads, the API says running 1.0.0
#   2. upgrade it (1.1.0)                        -> it loads, running 1.1.0
#   3. upgrade it to a build that can't load     -> the start goes on, the plugin is failed, health-failed logged
#   4. roll it back                              -> 1.1.0 loads again, a clean start
#   5. remove it                                 -> gone, its data folder kept, a clean start
#
# Every change is staged while the server is stopped and applied at the next start, as an administrator would do it.
# The test plugin is built here with helix-plugin-core's PackageWriter (in the command line's jar), unsigned, so this
# throwaway server sets allow-unsigned=true. Any step that doesn't behave as written fails the script.
#
#   ci-plugin-manager-e2e.sh <pentaho-server-ce zip> <work folder>
#
# Startup is watched in the logs only (no requests with credentials while it starts: they can lock the admin
# account); after each start a few requests check the result. Ports: PENTAHO_E2E_PORT (8080),
# PENTAHO_E2E_SHUTDOWN_PORT (8005), PENTAHO_E2E_HSQLDB_PORT (9001).
set -uo pipefail

ZIP=$1
WORK=$2
PORT=${PENTAHO_E2E_PORT:-8080}
SHUTDOWN_PORT=${PENTAHO_E2E_SHUTDOWN_PORT:-8005}
HSQLDB_PORT=${PENTAHO_E2E_HSQLDB_PORT:-9001}
TIMEOUT=${PENTAHO_E2E_TIMEOUT:-900}
ID=e2e-demo

fail() { echo "::error title=Plugin Manager e2e::$*"; exit 1; }
step() { echo; echo "== $*"; }

rm -rf "$WORK" && mkdir -p "$WORK" || fail "cannot create $WORK"
unzip -q "$ZIP" -d "$WORK" || fail "cannot unzip $ZIP"
SRV="$WORK/pentaho-server"
SYSTEM="$SRV/pentaho-solutions/system"
LOGS="$SRV/tomcat/logs"
BASE="http://localhost:$PORT/pentaho"
[ -x "$SRV/helix-plugins.sh" ] || fail "the zip has no helix-plugins.sh (CWBA-564)"
[ -f "$SRV/plugin-manager/lib/helix-plugins.jar" ] || fail "the zip has no plugin-manager/lib/helix-plugins.jar"

sed -i.bak -e "s/port=\"8080\"/port=\"$PORT\"/" -e "s/port=\"8005\"/port=\"$SHUTDOWN_PORT\"/" "$SRV/tomcat/conf/server.xml"
if [ "$HSQLDB_PORT" != 9001 ]; then
  WEBXML="$SRV/tomcat/webapps/pentaho/WEB-INF/web.xml"
  sed -i.bak -e "/<param-name>hsqldb-port<\/param-name>/{n;s#<param-value>[0-9]*</param-value>#<param-value>$HSQLDB_PORT</param-value>#;}" "$WEBXML"
fi
printf '# the e2e test only: its test plugin is not signed\nallow-unsigned=true\n' \
  > "$SYSTEM/.plugin-manager/plugin-manager.properties" || fail "cannot write plugin-manager.properties"

# --- the test plugin: three builds of one id ------------------------------------------------------------------------
PKGS="$WORK/packages"
mkdir -p "$PKGS"
make_package() {  # <version> <plugin.xml text>
  local v=$1 dir="$WORK/build-$1"
  mkdir -p "$dir/server"
  printf '%s\n' "$2" > "$dir/server/plugin.xml"
  printf '%s\n' "$v" > "$dir/server/version.txt"
  cat > "$dir/helix-plugin.json" <<EOF
{"manifestVersion": 1, "id": "$ID", "name": "E2E demo", "version": "$v", "vendor": "Helix", "kind": "server",
 "license": "none", "requires": {"helix": ">=1.0.0 <2.0.0", "java": 17},
 "data": [{"root": "system", "path": "$ID-data"}]}
EOF
  echo '{"bomFormat": "CycloneDX", "specVersion": "1.5", "components": []}' > "$dir/sbom.json"
  java -cp "$SRV/plugin-manager/lib/helix-plugins.jar" org.pentaho.helix.plugins.pkg.PackageWriter \
    --manifest "$dir/helix-plugin.json" --server "$dir/server" --sbom "$dir/sbom.json" --out "$PKGS" >/dev/null \
    || fail "could not build the test package $v"
}
make_package 1.0.0 "<plugin title=\"$ID\" name=\"$ID\"></plugin>"
make_package 1.1.0 "<plugin title=\"$ID\" name=\"$ID\"></plugin>"
# 1.2.0 can't load: its plugin.xml is not XML
make_package 1.2.0 "<plugin title=\"$ID\" name=\"$ID\""
ls "$PKGS"

# --- server control -------------------------------------------------------------------------------------------------
export JAVA_XMS=1024m JAVA_XMX=${JAVA_XMX:-4096m}
running=""
stop() {
  [ -n "$running" ] || return 0
  ( cd "$SRV" && ./stop-pentaho.sh >/dev/null 2>&1 )
  for (( i = 0; i < 120; i += 2 )); do
    (exec 3<>"/dev/tcp/localhost/$PORT") 2>/dev/null || { running=""; return 0; }
    sleep 2
  done
  fail "the server still answers on port $PORT 120s after stop-pentaho.sh"
}
trap stop EXIT

START=0
start() {  # waits in the logs until the start finished; each start gets fresh logs (the earlier ones are kept)
  START=$(( START + 1 ))
  for f in catalina.out pentaho.log; do
    [ -f "$LOGS/$f" ] && mv "$LOGS/$f" "$LOGS/$f.start-$(( START - 1 ))"
  done
  ( cd "$SRV" && ./start-pentaho.sh >/dev/null ) || fail "start-pentaho.sh failed"
  running=yes
  for (( i = 0; i < TIMEOUT; i += 5 )); do
    if grep -q 'Context \[/pentaho\] startup failed\|One or more listeners failed to start' "$LOGS/catalina.out" 2>/dev/null; then
      tail -80 "$LOGS/catalina.out"; fail "start $START: the webapp failed to start"
    fi
    if grep -q 'Server startup in' "$LOGS/catalina.out" 2>/dev/null \
      && grep -qE 'Helix BI Platform started in|The system has finished initializing' "$LOGS/pentaho.log" 2>/dev/null; then
      return 0
    fi
    sleep 5
  done
  tail -80 "$LOGS/catalina.out" 2>/dev/null; tail -80 "$LOGS/pentaho.log" 2>/dev/null
  fail "start $START: the server did not finish starting within ${TIMEOUT}s"
}

# ERROR/FATAL lines in pentaho.log while starting, and SEVERE in catalina.out, other than those matching $1
start_errors() {
  local allowed=${1:-'^$'} end
  end=$(grep -nE 'Helix BI Platform started in|The system has finished initializing' "$LOGS/pentaho.log" | head -1 | cut -d: -f1)
  { grep 'SEVERE' "$LOGS/catalina.out" 2>/dev/null
    head -n "${end:-999999}" "$LOGS/pentaho.log" | grep -E '^[0-9-]+ [0-9:,]+ (ERROR|FATAL) '
  } | grep -vE "$allowed" | head -40
}
clean_start() {
  local errs
  errs=$(start_errors)
  [ -z "$errs" ] || { echo "$errs"; fail "$1: errors while starting (above)"; }
}

api() { curl -sS --fail -u admin:password -H 'Accept: application/json' "$BASE/api/plugin-manager/$1"; }
plugin_json() { api v1/installed | jq -c --arg id "$ID" '[.. | objects | select(.id? == $id)] | first // empty'; }
registered() { api ids | grep -q "\"$ID\""; }

# staged while stopped: exit code 3 (restart needed) is the only success
cli() {
  local out code
  out=$("$SRV/helix-plugins.sh" "$@" 2>&1); code=$?
  grep -v DEBUG <<< "$out"
  echo "$code"
}
stage() {
  local code
  code=$(cli "$@" | tee /dev/stderr | tail -1)
  [ "$code" = 3 ] || fail "helix-plugins.sh $* exited $code, not 3 (staged)"
}
expect_plugin() {  # <step> <version> <status>
  local p
  p=$(plugin_json) || fail "$1: the installed-plugins request failed"
  echo "API: $p"
  [ -n "$p" ] || fail "$1: the API does not list $ID"
  [ "$(jq -r .version <<< "$p")" = "$2" ] || fail "$1: the API says $ID $(jq -r .version <<< "$p"), expected $2"
  [ "$(jq -r .status <<< "$p")" = "$3" ] || fail "$1: the API says $ID is $(jq -r .status <<< "$p"), expected $3"
}
nothing_waiting() {
  "$SRV/helix-plugins.sh" status >/dev/null 2>&1
  local code=$?
  [ "$code" = 2 ] || fail "$1: the Plugin Manager still has changes waiting or failed (status exit $code)"
}

# --- 1. install -----------------------------------------------------------------------------------------------------
step "1. install $ID 1.0.0"
stage install --yes "$PKGS/$ID-1.0.0.hpk"
start
clean_start "install"
registered || fail "install: $ID is not registered"
expect_plugin install 1.0.0 running
nothing_waiting install
[ -f "$SYSTEM/$ID/plugin.xml" ] || fail "install: no $ID folder in pentaho-solutions/system"
mkdir -p "$SYSTEM/$ID-data" && echo "kept across remove" > "$SYSTEM/$ID-data/keep.txt"
stop

# --- 2. upgrade -----------------------------------------------------------------------------------------------------
step "2. upgrade $ID to 1.1.0"
stage upgrade --yes "$PKGS/$ID-1.1.0.hpk"
start
clean_start "upgrade"
registered || fail "upgrade: $ID is not registered"
expect_plugin upgrade 1.1.0 running
nothing_waiting upgrade
stop

# --- 3. an upgrade that can't load ----------------------------------------------------------------------------------
step "3. upgrade $ID to 1.2.0, which can't load"
stage upgrade --yes "$PKGS/$ID-1.2.0.hpk"
start
grep -q "Plugin Manager: $ID 1.2.0 was put in place at this start but did not load" "$LOGS/pentaho.log" \
  || fail "failed start: no health-failed line for $ID 1.2.0 in pentaho.log"
# the only errors allowed are about the broken plugin (the platform frames its plugin errors with "Error: Pentaho" and
# "Error end:" lines; what is inside the frame must still name the plugin)
errs=$(start_errors "$ID|plugin\.xml|Logger\] Error: Pentaho\$|Logger\] Error end:\$")
[ -z "$errs" ] || { echo "$errs"; fail "failed start: errors other than the broken plugin's (above)"; }
registered && fail "failed start: $ID 1.2.0 is registered, but its plugin.xml is broken"
api ids | grep -q '"common-ui"' || fail "failed start: the other plugins did not load (no common-ui)"
expect_plugin "failed start" 1.2.0 failed
stop

# --- 4. roll back ---------------------------------------------------------------------------------------------------
step "4. roll $ID back"
stage rollback --yes "$ID"
start
clean_start "rollback"
registered || fail "rollback: $ID is not registered"
expect_plugin rollback 1.1.0 running
nothing_waiting rollback
stop

# --- 5. remove ------------------------------------------------------------------------------------------------------
step "5. remove $ID"
stage remove --yes "$ID"
start
clean_start "remove"
registered && fail "remove: $ID is still registered"
[ -z "$(plugin_json)" ] || fail "remove: the API still lists $ID"
[ ! -e "$SYSTEM/$ID" ] || fail "remove: the $ID folder is still in pentaho-solutions/system"
[ "$(cat "$SYSTEM/$ID-data/keep.txt" 2>/dev/null)" = "kept across remove" ] \
  || fail "remove: the data folder $ID-data was not kept"
nothing_waiting remove
stop

echo
echo "Plugin Manager e2e passed: install, upgrade, a failed start, roll back and remove behaved as written"
