#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-773: the optional Legacy dashboards packages (CDF, CDA, CGG and CDE) end to end on a fresh Pentaho Server CE,
# headless, with the zip's own command line (helix-plugins.sh) and plain requests:
#
#   1. the server without them   -> a clean start, none of the four registered, a report and the scheduler work,
#                                   the console's pages name none of them, CDA's CSRF exemption is gone, the report
#                                   prompt's libraries are there (CWBA-834)
#   2. install the four packages -> a clean start, all four registered, their samples imported, a CDE and a CDF
#                                   dashboard render, CDA's query read is exempt again, the framework's configuration
#                                   takes the report prompt's library ids over (CWBA-834)
#   3. remove them               -> a clean start, none registered, the CDE dashboard no longer renders, the CSRF
#                                   exemption is gone again; the samples stay in the repository (users' content)
#
#   ci-legacy-dashboards-e2e.sh <pentaho-server-ce zip> <folder with the four .hpk files> <work folder>
#
# The packages are unsigned CI builds, so this throwaway server sets allow-unsigned=true. Startup is watched in the logs
# only (no requests with credentials while it starts: they can lock the admin account). Ports: PENTAHO_E2E_PORT
# (8080), PENTAHO_E2E_SHUTDOWN_PORT (8005), PENTAHO_E2E_HSQLDB_PORT (9001).
set -uo pipefail

ZIP=$1
PACKAGES=$2
WORK=$3
PORT=${PENTAHO_E2E_PORT:-8080}
SHUTDOWN_PORT=${PENTAHO_E2E_SHUTDOWN_PORT:-8005}
HSQLDB_PORT=${PENTAHO_E2E_HSQLDB_PORT:-9001}
TIMEOUT=${PENTAHO_E2E_TIMEOUT:-900}
IDS=(pentaho-cdf cda cgg pentaho-cdf-dd)   # install order: CDE needs the other three
CDE=":public:plugin-samples:pentaho-cdf-dd:tests:ccc_bullet.wcdf"
CDF=":public:plugin-samples:pentaho-cdf:50-dashboardtypes:4-clean:clean_dashboard.xcdf"
PROMPT_LIBS_CFG="content/helix-prompt-libs/js/prompt-libs-require-js-cfg.js"
CHECK_PROMPT_LIBS="$(cd "$(dirname "$0")" && pwd)/ci-prompt-libs-check.js"

fail() { echo "::error title=Legacy dashboards e2e::$*"; exit 1; }
step() { echo; echo "== $*"; }

case "$PACKAGES" in /*) ;; *) PACKAGES="$PWD/$PACKAGES" ;; esac
for id in "${IDS[@]}"; do
  compgen -G "$PACKAGES/$id-*.hpk" >/dev/null || fail "no $id-*.hpk in $PACKAGES"
done
rm -rf "$WORK" && mkdir -p "$WORK" || fail "cannot create $WORK"
unzip -q "$ZIP" -d "$WORK" || fail "cannot unzip $ZIP"
SRV="$WORK/pentaho-server"
SYSTEM="$SRV/pentaho-solutions/system"
LOGS="$SRV/tomcat/logs"
BASE="http://localhost:$PORT/pentaho"
JAR="$WORK/cookies"
[ -x "$SRV/helix-plugins.sh" ] || fail "the zip has no helix-plugins.sh (CWBA-564)"
for id in "${IDS[@]}"; do
  [ ! -e "$SYSTEM/$id" ] || fail "the zip still has system/$id: CDF, CDE, CDA and CGG are packages now"
done
! compgen -G "$SYSTEM/default-content/plugin-samples.zip*" >/dev/null || fail "the zip still has plugin-samples.zip"

sed -i.bak -e "s/port=\"8080\"/port=\"$PORT\"/" -e "s/port=\"8005\"/port=\"$SHUTDOWN_PORT\"/" "$SRV/tomcat/conf/server.xml"
sed -i.bak -e "s#localhost:8080#localhost:$PORT#g" "$SYSTEM/server.properties"
if [ "$HSQLDB_PORT" != 9001 ]; then
  sed -i.bak -e "/<param-name>hsqldb-port<\/param-name>/{n;s#<param-value>[0-9]*</param-value>#<param-value>$HSQLDB_PORT</param-value>#;}" \
    "$SRV/tomcat/webapps/pentaho/WEB-INF/web.xml"
  sed -i.bak -e "s#localhost:9001#localhost:$HSQLDB_PORT#g" "$SRV/tomcat/webapps/pentaho/META-INF/context.xml"
fi
printf '# the e2e test only: the packages are unsigned CI builds\nallow-unsigned=true\n' \
  > "$SYSTEM/.plugin-manager/plugin-manager.properties" || fail "cannot write plugin-manager.properties"

# --- server control (as ci-plugin-manager-e2e.sh) --------------------------------------------------------------------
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
start() {
  START=$(( START + 1 ))
  for f in catalina.out pentaho.log; do
    [ -f "$LOGS/$f" ] && mv "$LOGS/$f" "$LOGS/$f.start-$(( START - 1 ))"
  done
  rm -f "$JAR"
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

get() { curl -sS -u admin:password -o "$WORK/body" -w '%{http_code}' "$BASE/${1// /%20}"; }
ids() { curl -sS --fail -u admin:password -H 'Accept: application/json' "$BASE/api/plugin-manager/ids"; }
# (the answer is read whole before grep: with pipefail, "curl | grep -q" fails when grep exits before curl's last
# write and curl gets SIGPIPE, which is what made run 51250031876 read a CSRF rejection as an exemption)
registered() { local list; list=$(ids) && grep -q "\"$1\"" <<< "$list"; }
# a POST signed in by the session cookie, without the CSRF token: 403 with X-CSRF-REJECTED when the path isn't exempt
# (a fresh form sign-in each time, as ci-oak-smoke.sh does: sessions don't survive the restarts between the steps)
csrf_rejected() {
  local signin got
  rm -f "$JAR"
  signin=$(curl -sS -o /dev/null -w '%{http_code} %{redirect_url}' -c "$JAR" -b "$JAR" \
    --data-urlencode j_username=admin --data-urlencode j_password=password "$BASE/j_spring_security_check")
  [[ "$signin" == 302* && "$signin" != *login_error* ]] || fail "the form sign-in did not sign in: $signin"
  got=$(curl -sS -o /dev/null -D - -c "$JAR" -b "$JAR" -X POST -d path=/x "$BASE/$1" | tr -d '\r')
  echo "  POST $1 without the CSRF token: $(head -1 <<< "$got")$(grep -qi '^x-csrf-rejected: true' <<< "$got" && echo ', X-CSRF-REJECTED')" >&2
  grep -qi '^x-csrf-rejected: true' <<< "$got"
}
# waits for a repository file (the default content is imported in the background after the start)
wait_for_file() {
  local code
  for (( i = 0; i < 300; i += 5 )); do
    code=$(get "api/repo/files/$1/properties")
    [ "$code" = 200 ] && return 0
    sleep 5
  done
  fail "$2: $1 is not in the repository after 300s (last answer $code)"
}
cli() {
  local out code
  out=$("$SRV/helix-plugins.sh" "$@" 2>&1); code=$?
  grep -v DEBUG <<< "$out" >&2
  echo "$code"
}
stage() {
  local code
  code=$(cli "$@" | tail -1)
  [ "$code" = 3 ] || fail "helix-plugins.sh $* exited $code, not 3 (staged)"
}

# CWBA-1125: the samples the test uses (Meridian Health's report) come with the samples packages of the same commit,
# built by ci-sample-packages.sh and named by SAMPLES_PACKAGES; installed before the first start, as an administrator would
if [ -n "${SAMPLES_PACKAGES:-}" ]; then
  case "$SAMPLES_PACKAGES" in /*) ;; *) SAMPLES_PACKAGES="$PWD/$SAMPLES_PACKAGES" ;; esac
  compgen -G "$SAMPLES_PACKAGES/samples-*.hpk" >/dev/null || fail "no samples-*.hpk in $SAMPLES_PACKAGES"
  for p in "$SAMPLES_PACKAGES"/samples-*.hpk; do
    stage install --yes "$p"
  done
fi

# --- 1. without the packages ------------------------------------------------------------------------------------------
step "1. a server without the Legacy dashboards"
start
clean_start "without"
for id in "${IDS[@]}"; do
  registered "$id" && fail "without: $id is registered"
done
registered common-ui || fail "without: common-ui is not registered (it stays in the server)"
wait_for_file ":public:Meridian Health:Reports:Encounter Summary.prpt" "without"
code=$(get "api/repos/:public:Meridian Health:Reports:Encounter Summary.prpt/viewer")
[ "$code" = 200 ] || fail "without: the report viewer answered $code"
code=$(get "plugin/scheduler-plugin/api/scheduler/getJobs")
[ "$code" = 200 ] || fail "without: the scheduler's job list answered $code"
# CWBA-834: the classic report prompt loads the framework's libraries ("cdf/lib/...") through RequireJS; without the
# Legacy dashboards they come from system/helix-prompt-libs, configured on every page, each file there
registered helix-prompt-libs || fail "without: helix-prompt-libs (the report prompt's libraries) is not registered"
[ -s "$SYSTEM/helix-prompt-libs/THIRD-PARTY-NOTICES.txt" ] || fail "without: helix-prompt-libs has no THIRD-PARTY-NOTICES.txt"
code=$(get "webcontext.js?context=reporting")
[ "$code" = 200 ] && grep -q "$PROMPT_LIBS_CFG" "$WORK/body" \
  || fail "without: webcontext.js ($code) doesn't load the report prompt's library configuration"
code=$(get "$PROMPT_LIBS_CFG")
[ "$code" = 200 ] || fail "without: the report prompt's library configuration answered $code"
cp "$WORK/body" "$WORK/prompt-libs-cfg.js"
urls=$(node "$CHECK_PROMPT_LIBS" files "$WORK/prompt-libs-cfg.js" /pentaho/) || fail "without: cannot read $PROMPT_LIBS_CFG"
n=0
for url in $urls; do
  code=$(get "${url#/pentaho/}")
  [ "$code" = 200 ] || fail "without: $url, which the report prompt loads, answered $code"
  n=$(( n + 1 ))
done
echo "  the report prompt's $n library files answer 200"
for page in "" "webcontext.js?context=mantle" "console/home"; do
  code=$(get "$page")
  case "$code" in 200|302) ;; *) fail "without: /$page answered $code" ;; esac
  ! grep -qE 'pentaho-cdf|plugin/cda|plugin/cgg|cdf-dd' "$WORK/body" || fail "without: /$page names CDF, CDE, CDA or CGG"
done
csrf_rejected plugin/cda/api/doQuery || fail "without: CDA's query path is still exempt from the CSRF check"
csrf_rejected api/repos/pentaho-cdf-dd/x || fail "without: CDE's resources are still exempt from the CSRF check"
csrf_rejected "api/repos/$CDE/parameter" && fail "without: the report parameter read lost its exemption"
stop

# --- 2. install them --------------------------------------------------------------------------------------------------
step "2. install the four packages"
# CDE needs the other three installed, not just staged: stage them, apply (the server is stopped), then stage CDE
for id in "${IDS[@]}"; do
  if [ "$id" = pentaho-cdf-dd ]; then
    code=$(cli apply | tail -1)
    case "$code" in 0|3) ;; *) fail "helix-plugins.sh apply exited $code" ;; esac
  fi
  stage install --yes "$(ls "$PACKAGES/$id"-*.hpk | head -1)"
done
start
clean_start "install"
for id in "${IDS[@]}"; do
  registered "$id" || fail "install: $id is not registered"
  [ -f "$SYSTEM/.plugin-manager/installed/$id/helix-plugin.json" ] || fail "install: the Plugin Manager has no record of $id"
done
wait_for_file "$CDE" "install"
wait_for_file "$CDF" "install"
code=$(get "api/repos/$CDE/generatedContent")
[ "$code" = 200 ] && grep -q 'Bullet chart testcase' "$WORK/body" || fail "install: the CDE dashboard answered $code"
code=$(get "api/repos/$CDF/generatedContent")
[ "$code" = 200 ] && grep -qi 'clean' "$WORK/body" || fail "install: the CDF dashboard answered $code"
# CWBA-697: all six of CGG's d3 examples draw a PNG (2 and 5 failed on dom.js's insertBefore under strict mode)
for n in 1 2 3 4 5 6; do
  code=$(get "plugin/cgg/api/services/draw?script=/system/cgg/static/d3-examples/example-d3-$n.js&outputType=png")
  [ "$code" = 200 ] && [ "$(head -c 4 "$WORK/body" | od -An -tx1 | tr -d ' \n')" = 89504e47 ] \
    || fail "install: CGG's d3 example $n answered $code, not a PNG"
done
grep -q "^pentaho-cdf-dd/pentaho-cdf-dd-samples.zip=" "$SYSTEM/.plugin-manager/imported-default-content.properties" \
  || fail "install: imported-default-content.properties doesn't list CDE's samples"
# CWBA-834: both configurations are loaded now; whichever runs first, every library id the prompt uses must end up
# with the framework's own file, so nothing is loaded twice or from helix-prompt-libs
code=$(get "webcontext.js?context=reporting")
[ "$code" = 200 ] && grep -q "$PROMPT_LIBS_CFG" "$WORK/body" && grep -q "content/pentaho-cdf/js/cdf-require-js-cfg.js" "$WORK/body" \
  || fail "install: webcontext.js ($code) doesn't load both library configurations"
code=$(get "$PROMPT_LIBS_CFG"); [ "$code" = 200 ] || fail "install: $PROMPT_LIBS_CFG answered $code"
cp "$WORK/body" "$WORK/prompt-libs-cfg.js"
code=$(get "content/pentaho-cdf/js/cdf-require-js-cfg.js"); [ "$code" = 200 ] || fail "install: CDF's configuration answered $code"
cp "$WORK/body" "$WORK/cdf-cfg.js"
node "$CHECK_PROMPT_LIBS" takeover "$WORK/prompt-libs-cfg.js" "$WORK/cdf-cfg.js" /pentaho/ \
  || fail "install: the report prompt's library ids are not all the framework's (above)"
csrf_rejected plugin/cda/api/doQuery && fail "install: CDA's query path is not exempt from the CSRF check"
csrf_rejected plugin/cda/api/clearCache || fail "install: CDA's clearCache is exempt from the CSRF check"
stop

# --- 3. remove them ---------------------------------------------------------------------------------------------------
step "3. remove the four packages"
# the others can go once CDE is gone, not just staged for removal: remove CDE, apply, then the other three
stage remove --yes pentaho-cdf-dd
code=$(cli apply | tail -1)
case "$code" in 0|3) ;; *) fail "helix-plugins.sh apply exited $code" ;; esac
for id in cgg cda pentaho-cdf; do
  stage remove --yes "$id"
done
start
clean_start "remove"
for id in "${IDS[@]}"; do
  registered "$id" && fail "remove: $id is still registered"
  [ ! -e "$SYSTEM/$id" ] || fail "remove: system/$id is still there"
done
code=$(get "api/repos/$CDE/generatedContent")
[ "$code" = 200 ] && grep -q 'Bullet chart testcase' "$WORK/body" && fail "remove: the CDE dashboard still renders"
code=$(get "api/repo/files/$CDE/properties")
[ "$code" = 200 ] || fail "remove: the samples were removed from the repository ($code); they are users' content"
csrf_rejected plugin/cda/api/doQuery || fail "remove: CDA's query path is still exempt from the CSRF check"
stop

echo
echo "Legacy dashboards e2e: all steps passed."
