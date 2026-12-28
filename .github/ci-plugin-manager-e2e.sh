#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-591: the Plugin Manager end to end on a fresh Pentaho Server CE, headless, with the zip's own command line
# (helix-plugins.sh, CWBA-564) and the Plugin Manager API:
#
#   1. install a test plugin (1.0.0)            -> it loads, the API says running 1.0.0
#   2. upgrade it (1.1.0)                        -> it loads, running 1.1.0
#   3. upgrade it to a build that can't load     -> the start goes on, the plugin is failed, health-failed logged
#   4. roll it back                              -> 1.1.0 loads again, a clean start
#   5. remove it                                 -> gone, its data folder kept, a clean start
#   6. install it again                          -> it loads, running 1.1.0
#
# The test plugin declares a permission (held by Administrator) that guards a menu, a file type and its API. After
# steps 1, 3, 5 and 6 GET /api/helix/hidden is read as a test user without it and as the administrator (CWBA-1131):
# hidden for "permission", with the permission's label in each of the five languages; its file type "not-installed"
# while the plugin can't load; nothing left once it is removed; hidden again once it is back.
#
# CWBA-1230: the test plugin has a static app.js that says its version, with max-age=86400 in settings.xml as reporting
# has. After step 1 it is served with an ETag and no-cache, and asking again with that ETag answers 304. After step 2,
# a browser that still has the 1.0.0 file (sends its ETag) gets the 1.1.0 file.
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
  mkdir -p "$dir/server/static"
  printf "console.log('%s %s');\n" "$ID" "$v" > "$dir/server/static/app.js"
  printf '<settings><cache>true</cache><max-age>86400</max-age></settings>\n' > "$dir/server/settings.xml"
  cat > "$dir/helix-plugin.json" <<EOF
{"manifestVersion": 1, "id": "$ID", "name": "E2E demo", "version": "$v", "vendor": "Helix", "kind": "server",
 "license": "none", "requires": {"helix": ">=1.0.0 <2.0.0", "java": 17},
 "data": [{"root": "system", "path": "$ID-data"}],
 "permissions": [{"id": "e2e.design", "name": "Design E2E demos", "defaultRoles": ["Administrator"],
   "labels": {"de": "E2E-Demos entwerfen", "es": "Diseñar demos E2E", "fr": "Concevoir des démos E2E", "zh-CN": "设计 E2E 演示"}}],
 "provides": {
   "menus": [{"id": "admin.perspective.overlay.$ID", "guards": {"view": "e2e.design"}}],
   "contentTypes": [{"id": "e2edemo", "guards": {"view": "e2e.design"}}],
   "restPaths": [{"path": "/plugin/$ID/api", "guards": {"view": "e2e.design"}}]}}
EOF
  echo '{"bomFormat": "CycloneDX", "specVersion": "1.5", "components": []}' > "$dir/sbom.json"
  java -cp "$SRV/plugin-manager/lib/helix-plugins.jar" org.pentaho.helix.plugins.pkg.PackageWriter \
    --manifest "$dir/helix-plugin.json" --server "$dir/server" --sbom "$dir/sbom.json" --out "$PKGS" >/dev/null \
    || fail "could not build the test package $v"
}
STATIC="<static-paths><static-path url=\"/$ID/static\" localFolder=\"static\"/></static-paths>"
make_package 1.0.0 "<plugin title=\"$ID\" name=\"$ID\">$STATIC</plugin>"
make_package 1.1.0 "<plugin title=\"$ID\" name=\"$ID\">$STATIC</plugin>"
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

# --- what the console hides (CWBA-1131) -----------------------------------------------------------------------------
# a test user without the plugin's permission; made once the server first runs, with a password used nowhere else
ANALYST=e2e-analyst
ANALYST_PW="E2e-$(od -An -N6 -tx1 /dev/urandom | tr -d ' \n')"
csrf_put() {  # <api path> <json body>: as the administrator, with the CSRF token the server asks for
  local url="$BASE/api/$1" headers name token
  headers=$(curl -sS -u admin:password -D - -o /dev/null "$BASE/api/csrf/token?url=$(jq -rn --arg u "$url" '$u|@uri')")
  name=$(tr -d '\r' <<< "$headers" | sed -n 's/^[Xx]-[Cc][Ss][Rr][Ff]-[Hh]eader: //p')
  token=$(tr -d '\r' <<< "$headers" | sed -n 's/^[Xx]-[Cc][Ss][Rr][Ff]-[Tt]oken: //p')
  curl -sS --fail -o /dev/null -u admin:password -X PUT -H 'Content-Type: application/json' \
    ${name:+-H "$name: $token"} --data-binary @- "$url" <<< "$2"
}
make_analyst() {
  local body
  body=$(jq -cn --arg u "$ANALYST" --arg p "ENC:$(printf '%s' "$ANALYST_PW" | base64)" '{userName: $u, password: $p}')
  csrf_put userroledao/createUser "$body" || fail "could not make the test user $ANALYST"
}
hidden_as() {  # <user> <password> [language]: GET /api/helix/hidden
  curl -sS --fail -u "$1:$2" -H 'Accept: application/json' ${3:+-H "Accept-Language: $3"} "$BASE/api/helix/hidden"
}
# the analyst's hidden block names the plugin's menu, API and file type for its permission, with the label in each
# language; with "admin", the administrator's (who holds it from the plugin's first install) names none of them
expect_hidden_for_permission() {  # <step> [admin]
  local lang label expected h
  for lang in en de es fr zh-CN; do
    case $lang in
      en) expected="Design E2E demos" ;; de) expected="E2E-Demos entwerfen" ;; es) expected="Diseñar demos E2E" ;;
      fr) expected="Concevoir des démos E2E" ;; zh-CN) expected="设计 E2E 演示" ;;
    esac
    h=$(hidden_as "$ANALYST" "$ANALYST_PW" "$lang") || fail "$1: GET /api/helix/hidden as $ANALYST failed"
    [ "$lang" = en ] && echo "hidden for $ANALYST: $h"
    label=$(jq -r --arg m "admin.perspective.overlay.$ID" '.menus[] | select(.id == $m and .reason == "permission") | .label' <<< "$h")
    [ "$label" = "$expected" ] || fail "$1: $ANALYST's hidden menus give the label '$label' in $lang, expected '$expected'"
    jq -e --arg id "$ID" '.newItems[] | select(.id == $id and .reason == "permission" and .permission == "e2e.design")' \
      <<< "$h" >/dev/null || fail "$1: $ANALYST's hidden New items don't name $ID ($lang)"
    jq -e '.contentTypes.e2edemo | select(.view == false and .reason == "permission")' <<< "$h" >/dev/null \
      || fail "$1: $ANALYST's hidden file types don't name e2edemo for its permission ($lang)"
  done
  [ "${2:-}" = admin ] || return 0
  h=$(hidden_as admin password) || fail "$1: GET /api/helix/hidden as admin failed"
  jq -e --arg id "$ID" '[.menus[], .newItems[], .adminTabs[]] | map(select(.plugin == $id)) | length == 0' <<< "$h" \
    >/dev/null && jq -e '.contentTypes.e2edemo == null' <<< "$h" >/dev/null \
    || fail "$1: the administrator, who holds e2e.design, has $ID items hidden: $h"
}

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
# CWBA-1230: GET the plugin's static app.js as a browser would, with an optional If-None-Match. Sets CODE, ETAG, BODY.
static_js() {
  local h="$WORK/static.headers" b="$WORK/static.body"
  CODE=$(curl -sS -u admin:password -D "$h" -o "$b" -w '%{http_code}' ${1:+-H "If-None-Match: $1"} \
    "$BASE/content/$ID/static/app.js")
  ETAG=$(tr -d '\r' < "$h" | awk 'tolower($1) == "etag:" { print $2 }')
  local cc
  cc=$(tr -d '\r' < "$h" | awk 'tolower($1) == "cache-control:" { $1 = ""; print substr($0, 2) }')
  BODY=$(cat "$b")
  [ "$cc" = "no-cache" ] || fail "static file: Cache-Control is '$cc', not no-cache"
  [ -n "$ETAG" ] || fail "static file: no ETag"
}

nothing_waiting() {
  "$SRV/helix-plugins.sh" status >/dev/null 2>&1
  local code=$?
  [ "$code" = 2 ] || fail "$1: the Plugin Manager still has changes waiting or failed (status exit $code)"
}

# CWBA-1125: a server with no samples package (production) starts clean with no business samples, and the samples
# importer has nothing to do: core needs no sample content at start
no_business_samples() {
  local public
  public=$(curl -sS --fail -u admin:password -H 'Accept: application/json' "$BASE/api/repo/files/:public/children") \
    || fail "$1: the /public listing failed"
  for b in "Meridian Health" "Flowboard SaaS" "Retail"; do
    ! jq -e --arg b "$b" '[.repositoryFileDto[]?.name] | index($b)' <<< "$public" >/dev/null \
      || fail "$1: /public/$b is there, with no samples package installed"
  done
  ! grep -q "SamplePackages\] Samples package" "$LOGS/pentaho.log" \
    || fail "$1: the samples importer did something with no samples package installed"
  # CWBA-1122: the sample databases come with their packages: only the server's own databases are served
  ! grep -h -E "HsqldbStartupListener: (Processing database (healthcare|saas|retail) |sample database )" \
      "$LOGS/pentaho.log" "$LOGS/catalina.out" 2>/dev/null \
    || fail "$1: a business sample database is served with no samples package installed"
  ! ls "$SRV"/tomcat/bin/data/hsqldb/{healthcare,saas,retail}db.* >/dev/null 2>&1 \
    || fail "$1: a business sample database has files with no samples package installed"
  grep -q "HsqldbStartupListener: Processing database datasets " "$LOGS/pentaho.log" "$LOGS/catalina.out" 2>/dev/null \
    || fail "$1: the log doesn't show the server's own databases starting (the check above would pass for nothing)"
  echo "$1: no business samples or sample databases, and the samples importer had nothing to do"
}

# --- 1. install -----------------------------------------------------------------------------------------------------
step "1. install $ID 1.0.0"
stage install --yes "$PKGS/$ID-1.0.0.hpk"
start
clean_start "install"
no_business_samples "install"
registered || fail "install: $ID is not registered"
expect_plugin install 1.0.0 running
nothing_waiting install
[ -f "$SYSTEM/$ID/plugin.xml" ] || fail "install: no $ID folder in pentaho-solutions/system"
make_analyst
expect_hidden_for_permission install admin
static_js
[ "$CODE" = 200 ] || fail "install: app.js answered $CODE"
[[ "$BODY" == *"$ID 1.0.0"* ]] || fail "install: app.js is not the 1.0.0 file: $BODY"
OLD_ETAG=$ETAG
static_js "$OLD_ETAG"
[ "$CODE" = 304 ] || fail "install: asking again with the same ETag answered $CODE, not 304"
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
# a browser that kept the 1.0.0 file asks with its ETag and gets the new one
static_js "$OLD_ETAG"
[ "$CODE" = 200 ] || fail "upgrade: a browser with the 1.0.0 app.js got $CODE, not the new file"
[[ "$BODY" == *"$ID 1.1.0"* ]] || fail "upgrade: app.js is not the 1.1.0 file: $BODY"
[ "$ETAG" != "$OLD_ETAG" ] || fail "upgrade: app.js kept the 1.0.0 ETag"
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
# its file type is out for the analyst and still seen (not run) by the administrator, who can clean up
h=$(hidden_as "$ANALYST" "$ANALYST_PW") || fail "failed start: GET /api/helix/hidden as $ANALYST failed"
echo "hidden for $ANALYST: $h"
jq -e --arg id "$ID" '.contentTypes.e2edemo | select(.reason == "not-installed" and .plugin == $id and .view == false)' \
  <<< "$h" >/dev/null || fail "failed start: $ANALYST's hidden file types don't give e2edemo as not installed"
jq -e --arg id "$ID" '.newItems[] | select(.id == $id and .reason == "not-installed")' <<< "$h" >/dev/null \
  || fail "failed start: $ANALYST's hidden New items don't give $ID as not installed"
h=$(hidden_as admin password) || fail "failed start: GET /api/helix/hidden as admin failed"
jq -e '.contentTypes.e2edemo | select(.reason == "not-installed" and .view == true and .run == false)' <<< "$h" \
  >/dev/null || fail "failed start: the administrator's hidden file types don't keep e2edemo in view: $h"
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
h=$(hidden_as "$ANALYST" "$ANALYST_PW") || fail "remove: GET /api/helix/hidden as $ANALYST failed"
echo "hidden for $ANALYST: $h"
jq -e --arg id "$ID" '([.menus[], .newItems[], .adminTabs[]] | map(select(.plugin == $id or .id == $id)) | length == 0)
  and .contentTypes.e2edemo == null' <<< "$h" >/dev/null || fail "remove: $ANALYST's hidden block still names $ID"
stop

# --- 6. install again -----------------------------------------------------------------------------------------------
step "6. install $ID again"
stage install --yes "$PKGS/$ID-1.1.0.hpk"
start
clean_start "install again"
registered || fail "install again: $ID is not registered"
expect_plugin "install again" 1.1.0 running
nothing_waiting "install again"
expect_hidden_for_permission "install again"
stop

echo
echo "Plugin Manager e2e passed: install, upgrade, a failed start, roll back, remove and install again behaved as" \
  "written, and the console's hidden items followed each"
