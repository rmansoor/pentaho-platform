#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWDI-330: a fresh server zip starts its own Tray and one worker, and Tray approves that worker by itself.
#
#   ci-bundled-tray.sh <pentaho-server-ce zip> <work folder>
#
# 1. First start: Tray and the worker run on 127.0.0.1; the tokens are owner-only and in no log; the worker is approved
#    for runs of this server by "bundled setup"; the server started too.
# 2. stop-pentaho.sh stops the worker, the server and Tray, and nothing that the launcher started is left.
# 3. Second start: the same tokens, the worker still approved.
# 4. Tray's port taken by another program: the server starts anyway, and the status says which port.
# 5. CWDI-393 (run as step 3b): start-pentaho-debug.sh starts Tray and the worker too, and stop-pentaho.sh stops them.
#    The debug scripts (.sh and .bat) carry the same launcher block as the start scripts; the .bat is only compared,
#    as CI runs no Windows.
# No request with the server's credentials is made (they can lock the admin account while it starts); Tray is asked
# with its own admin token, read from the owner-only file and never printed.
set -uo pipefail

ZIP=$1
WORK=$2
TIMEOUT=${PENTAHO_SMOKE_TIMEOUT:-900}
fail() { echo "::error title=Bundled Tray::$*"; exit 1; }

rm -rf "$WORK" && mkdir -p "$WORK" || fail "cannot create $WORK"
unzip -q "$ZIP" -d "$WORK" || fail "cannot unzip $ZIP"
SRV="$WORK/pentaho-server"
T="$SRV/tray"
for f in lib/helix-tray-launcher.jar lib/tray-server.jar bundled.properties README.txt; do
  [ -s "$T/$f" ] || fail "the zip has no tray/$f"
done
compgen -G "$T/worker/plugins/pentaho-tray-plugin/pentaho-tray-plugin-core-*.jar" >/dev/null || fail "the zip has no Tray worker plugin"
[ "$(ls "$T/worker/lib"/jetty-*.jar | wc -l)" -ge 7 ] || fail "the zip lacks the worker's Jetty jars"
grep -q '^mode=bundled$' "$T/bundled.properties" || fail "a new server must ship mode=bundled"

# CWDI-393: the debug start scripts start the bundled Tray exactly as the start scripts do.
launcher_block() {  # from the CWDI-330 comment up to where the script goes to Tomcat, line endings ignored
  tr -d '\r' < "$1" | awk '/CWDI-330/ { on = 1 } /^cd .*tomcat.bin/ { on = 0 } on'
}
for ext in sh bat; do
  a=$(launcher_block "$SRV/start-pentaho.$ext"); b=$(launcher_block "$SRV/start-pentaho-debug.$ext")
  grep -q 'helix-tray-launcher.jar" wait-ready' <<< "$a" || fail "start-pentaho.$ext has no launcher block"
  [ "$a" = "$b" ] || { diff <(echo "$a") <(echo "$b"); fail "start-pentaho-debug.$ext doesn't start the bundled Tray as start-pentaho.$ext does"; }
done

# Other ports, on a machine that already runs a Pentaho server (as ci-oak-smoke.sh): Tomcat's, its shutdown port and
# HSQLDB's. The server's own address follows, because the worker fetches runs from it.
PORT=${PENTAHO_SMOKE_PORT:-8080}
SHUTDOWN_PORT=${PENTAHO_SMOKE_SHUTDOWN_PORT:-8005}
HSQLDB_PORT=${PENTAHO_SMOKE_HSQLDB_PORT:-9001}
if [ "$PORT" != 8080 ] || [ "$SHUTDOWN_PORT" != 8005 ]; then
  sed -i.bak -e "s/port=\"8080\"/port=\"$PORT\"/" -e "s/port=\"8005\"/port=\"$SHUTDOWN_PORT\"/" "$SRV/tomcat/conf/server.xml"
  sed -i.bak -e "s#^fully-qualified-server-url=.*#fully-qualified-server-url=http://localhost:$PORT/pentaho/#" \
    "$SRV/pentaho-solutions/system/server.properties"
fi
if [ "$HSQLDB_PORT" != 9001 ]; then
  WEBXML="$SRV/tomcat/webapps/pentaho/WEB-INF/web.xml"
  sed -i.bak -e "/<param-name>hsqldb-port<\/param-name>/{n;s#<param-value>[0-9]*</param-value>#<param-value>$HSQLDB_PORT</param-value>#;}" "$WEBXML"
fi

LOGS="$SRV/tomcat/logs"
export JAVA_XMS=1024m JAVA_XMX=${JAVA_XMX:-4096m}
stop() { ( cd "$SRV" && ./stop-pentaho.sh >/dev/null 2>&1 ); }
trap stop EXIT

start_and_wait() {  # [start script], start-pentaho.sh by default
  local script=${1:-start-pentaho.sh}
  : > "$LOGS/catalina.out" 2>/dev/null
  ( cd "$SRV" && "./$script" ) || fail "$script failed"
  for (( i = 0; i < TIMEOUT; i += 5 )); do
    grep -q 'Server startup in' "$LOGS/catalina.out" 2>/dev/null && return 0
    sleep 5
  done
  tail -60 "$LOGS/catalina.out"; fail "the server didn't start within ${TIMEOUT}s"
}
state() { sed -n 's/^state=//p' "$T/status.properties" 2>/dev/null; }
reason() { sed -n 's/^reason=//p' "$T/status.properties" 2>/dev/null; }
secret() { sed -n "s/^$1=//p" "$T/data/secrets.properties"; }
worker() {  # Tray's view of the bundled worker, with Tray's admin token from the owner-only file
  curl -sf -H "Authorization: Bearer $(secret admin-token)" http://127.0.0.1:8099/api/v1/workers/helix-bundled-worker
}
wait_approved() {
  for (( i = 0; i < 180; i += 2 )); do
    w=$(worker) && [ "$(jq -r .state <<< "$w")" = ONLINE ] && [ "$(jq -r .serverRuns.state <<< "$w")" = approved ] && return 0
    sleep 2
  done
  echo "bundled Tray: $(state) $(reason)"
  echo "worker: $(worker | jq -c '{state, serverRuns}' 2>/dev/null)"; tail -40 "$T/logs/worker.log"
  fail "the bundled worker wasn't online and approved within 180 s"
}
mode() { stat -c %a "$1" 2>/dev/null || stat -f %Lp "$1"; }
sum() { if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi; }
listening() {  # the local addresses a port listens on
  if command -v ss >/dev/null; then ss -ltnH "sport = :$1" | awk '{print $4}'; else lsof -nP -iTCP:"$1" -sTCP:LISTEN | awk 'NR>1{print $9}'; fi
}

echo "== 1. first start"
start_and_wait
[ "$(state)" = running ] || { tail -40 "$T/logs/launcher.log"; fail "the bundled Tray doesn't run: $(reason)"; }
curl -sf http://127.0.0.1:8099/actuator/health >/dev/null || fail "Tray doesn't answer on 127.0.0.1:8099"
wait_approved
w=$(worker)
[ "$(jq -r .serverRuns.approvedBy <<< "$w")" = "bundled setup" ] || fail "the worker wasn't approved by the bundled setup"
[ "$(jq -r .advertisedUrl <<< "$w")" = "http://127.0.0.1:8098" ] || fail "the worker isn't on 127.0.0.1:8098"
echo "worker: $(jq -c '{state, slots, serverRuns: {state: .serverRuns.state, approvedBy: .serverRuns.approvedBy}}' <<< "$w")"
for p in 8099 8098; do
  listening "$p" | grep -qvE '^(127\.0\.0\.1|\[::ffff:127\.0\.0\.1\]):' \
    && fail "port $p listens beyond 127.0.0.1"
done
[ "$(mode "$T/data")" = 700 ] || fail "tray/data is $(mode "$T/data"), not 700"
[ "$(mode "$T/data/secrets.properties")" = 600 ] || fail "secrets.properties is $(mode "$T/data/secrets.properties"), not 600"
for k in registration-token admin-token submit-token carte-password; do
  v=$(secret "$k"); [ ${#v} -ge 40 ] || fail "$k is missing or short"
  if grep -rqF -- "$v" "$T/logs" "$LOGS" "$T/status.properties" 2>/dev/null; then fail "$k is in a log"; fi
done
ps -eo args | grep -F -e "$(secret admin-token)" -e "$(secret registration-token)" | grep -vq grep && fail "a token is on a command line"
SUM1=$(sum < "$T/data/secrets.properties")

echo "== 2. stop"
stop
for n in worker tray launcher; do
  v=$(sed -n "s/^$n=//p" "$T/data/pids.properties" 2>/dev/null)
  [ -n "$v" ] && kill -0 "${v%%@*}" 2>/dev/null && fail "$n (process ${v%%@*}) still runs after stop-pentaho.sh"
done
[ "$(state)" = stopped ] || fail "status after stop: $(state)"
grep -q 'Stopping worker' "$T/logs/launcher.log" || fail "the worker wasn't stopped first"

echo "== 3. second start keeps its tokens and approval"
start_and_wait
[ "$(sum < "$T/data/secrets.properties")" = "$SUM1" ] || fail "the tokens changed at the second start"
wait_approved
stop

echo "== 3b. debug start: start-pentaho-debug.sh starts Tray and the worker, stop-pentaho.sh stops them (CWDI-393)"
DEBUG_PORT=8044  # start-pentaho-debug.sh's JDWP port
[ -z "$(listening $DEBUG_PORT)" ] || fail "port $DEBUG_PORT is taken before the debug start"
start_and_wait start-pentaho-debug.sh
[ "$(state)" = running ] || { tail -40 "$T/logs/launcher.log"; fail "after start-pentaho-debug.sh the bundled Tray doesn't run: $(reason)"; }
wait_approved
[ -n "$(listening $DEBUG_PORT)" ] || fail "start-pentaho-debug.sh started no debugger port $DEBUG_PORT"
stop
for n in worker tray launcher; do
  v=$(sed -n "s/^$n=//p" "$T/data/pids.properties" 2>/dev/null)
  [ -n "$v" ] && kill -0 "${v%%@*}" 2>/dev/null && fail "$n (process ${v%%@*}) still runs after stopping a debug start"
done
[ "$(state)" = stopped ] || fail "status after stopping a debug start: $(state)"
for (( i = 0; i < 60; i++ )); do [ -z "$(listening $DEBUG_PORT)" ] && break; sleep 1; done
[ -z "$(listening $DEBUG_PORT)" ] || fail "the debugger port $DEBUG_PORT still listens after stop-pentaho.sh"

echo "== 4. Tray's port taken: the server starts anyway and says why"
# CWBA-962: right after a stop, port 8099 may still be held by the Tray that is shutting down, or by its closed
# connections (TIME_WAIT). The holder then failed to bind, nothing held the port, and Tray started normally. So: wait
# until nothing listens there, bind with SO_REUSEADDR (allowed over TIME_WAIT, never over a listener), retry a while,
# and start the server only once the holder is the one listening.
for (( i = 0; i < 60; i++ )); do [ -z "$(listening 8099)" ] && break; sleep 1; done
[ -z "$(listening 8099)" ] || fail "port 8099 still listens 60 s after stop-pentaho.sh"
READY="$WORK/port-held"
rm -f "$READY"
python3 - "$READY" <<'PY' &
import socket, sys, time
s = socket.socket()
s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
for _ in range(60):
    try:
        s.bind(("127.0.0.1", 8099))
        break
    except OSError:
        time.sleep(0.5)
else:
    sys.exit("cannot hold port 8099")
s.listen()
open(sys.argv[1], "w").close()  # only now is the port ours
time.sleep(900)
PY
HOLD=$!
trap 'kill $HOLD 2>/dev/null; stop' EXIT
for (( i = 0; i < 80; i++ )); do [ -e "$READY" ] && break; kill -0 $HOLD 2>/dev/null || break; sleep 0.5; done
[ -e "$READY" ] && kill -0 $HOLD 2>/dev/null || fail "the test couldn't take port 8099 itself"
start_and_wait
for (( i = 0; i < 60; i++ )); do [ "$(state)" = not_running ] && break; sleep 1; done
[ "$(state)" = not_running ] || fail "with port 8099 taken the status is $(state)"
reason | grep -q 'port 8099' || fail "the status doesn't name the taken port: $(reason)"
kill -0 $HOLD 2>/dev/null || fail "the program holding port 8099 ended during the check"
kill $HOLD
stop
trap - EXIT
echo "Bundled Tray: all checks passed."
