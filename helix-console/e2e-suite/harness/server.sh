#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-973: a throwaway Helix server for the e2e suite on a developer machine, from a pentaho-server-ce zip.
#
#   server.sh up <pentaho-server-ce zip> [<folder of plugin zips>]   unzip, move every port, start, wait
#   server.sh status                                                  is it running, on which port
#   server.sh down                                                    stop it (its own PID only) and delete it
#
# Ports (environment): E2E_PORT (8960), E2E_SHUTDOWN_PORT (8965), E2E_HSQLDB_PORT (9960). The server listens on
# 127.0.0.1 only. A port in use, or one the shared servers on this machine use, is refused. Every HSQLDB URL is moved
# off 9001, also the ones without a port (HSQLDB's default is 9001), and the script stops if one is left.
# The Tray and worker that come with the server (CWDI-330) are moved too: E2E_TRAY_PORT (8966), E2E_WORKER_PORT (8967),
# worker heap E2E_WORKER_HEAP (1g); `down` stops them with the server's own launcher.
# E2E_PREPARE names a command run with the server folder before the start.
# Start-up is watched in the logs only: no request with a password while the server starts (it can lock the account).
# The server and its files live in E2E_WORK (e2e-suite/.run); `down` deletes them.
# In CI the workflow uses .github/ci-oak-smoke.sh on the runner's port 8080 instead.
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
WORK=${E2E_WORK:-$(dirname "$HERE")/.run}
mkdir -p "$WORK" && WORK=$(cd "$WORK" && pwd -P)
PORT=${E2E_PORT:-8960}
SHUTDOWN_PORT=${E2E_SHUTDOWN_PORT:-8965}
HSQLDB_PORT=${E2E_HSQLDB_PORT:-9960}
TRAY_PORT=${E2E_TRAY_PORT:-8966}
WORKER_PORT=${E2E_WORKER_PORT:-8967}
WORKER_HEAP=${E2E_WORKER_HEAP:-1g}
TIMEOUT=${E2E_START_TIMEOUT:-900}
# the shared servers and services of the team's machines: never used, even when free at the moment
FORBIDDEN="8005 8080 8090 8095 8097 8183 8480 8481 8485 8570 8572 9001"
SRV="$WORK/pentaho-server"
PIDFILE="$WORK/server.pid"

fail() { echo "server.sh: $*" >&2; exit 1; }
listening() { lsof -nP -iTCP:"$1" -sTCP:LISTEN >/dev/null 2>&1; }

check_ports() {
  local p
  for p in "$PORT" "$SHUTDOWN_PORT" "$HSQLDB_PORT" "$TRAY_PORT" "$WORKER_PORT"; do
    [[ " $FORBIDDEN " != *" $p "* ]] || fail "port $p belongs to a shared server; choose another"
    ! listening "$p" || fail "port $p is in use"
  done
}

# Moves every port of a fresh unzipped server: Tomcat, HSQLDB (all the places that name it), and the server's own
# address (without it the security gate refuses every request with 403).
move_ports() {
  python3 -I - "$SRV" "$PORT" "$SHUTDOWN_PORT" "$HSQLDB_PORT" <<'PY'
import glob, re, sys
S, port, shutdown, hsql = sys.argv[1:5]
def edit(path, fn):
    text = open(path, encoding='latin-1').read()
    new = fn(text)
    if new != text:
        open(path, 'w', encoding='latin-1').write(new)
    return new
x = edit(f"{S}/tomcat/conf/server.xml", lambda s: s.replace('<Server port="8005"', f'<Server port="{shutdown}"')
         .replace('<Connector port="8080" protocol="HTTP/1.1"', f'<Connector address="127.0.0.1" port="{port}" protocol="HTTP/1.1"', 1))
assert f'address="127.0.0.1" port="{port}"' in x and f'<Server port="{shutdown}"' in x, "server.xml ports not moved"
w = edit(f"{S}/tomcat/webapps/pentaho/WEB-INF/web.xml",
         lambda s: re.sub(r"(<param-name>hsqldb-port</param-name>\s*<param-value>)\d+(</param-value>)", rf"\g<1>{hsql}\2", s))
assert f"<param-value>{hsql}</param-value>" in w, "web.xml hsqldb-port not moved"
edit(f"{S}/pentaho-solutions/system/pentaho.xml", lambda s: s.replace("<port>9001</port>", f"<port>{hsql}</port>"))
props = f"{S}/pentaho-solutions/system/server.properties"
edit(props, lambda s: re.sub(r"^fully-qualified-server-url=.*$", f"fully-qualified-server-url=http://localhost:{port}/pentaho/", s, flags=re.M))
p = edit(props, lambda s: re.sub(r"^#?\s*alternative-fully-qualified-server-urls=.*$",
                                 f"alternative-fully-qualified-server-urls=http://127.0.0.1:{port}/pentaho/", s, flags=re.M))
if "alternative-fully-qualified-server-urls=" not in p:
    edit(props, lambda s: s + f"\nalternative-fully-qualified-server-urls=http://127.0.0.1:{port}/pentaho/\n")
url = re.compile(r"jdbc:hsqldb:hsql://(localhost|127\.0\.0\.1)(:9001)?/")
for f in glob.glob(f"{S}/**/*", recursive=True):
    if not f.endswith((".properties", ".xml", ".cfg", ".conf", ".json", ".sh")) or "/tomcat/logs/" in f or "/jackrabbit/" in f:
        continue
    try:
        edit(f, lambda s: url.sub(f"jdbc:hsqldb:hsql://localhost:{hsql}/", s)
             .replace("localhost:9001/", f"localhost:{hsql}/").replace("-port 9001", f"-port {hsql}"))
    except (IsADirectoryError, PermissionError):
        pass
PY
  local hits
  hits=$(grep -rInE --include='*.properties' --include='*.xml' --include='*.cfg' --include='*.conf' --include='*.json' --include='*.sh' \
    'hsql://(localhost|127\.0\.0\.1)(:9001)?/|localhost:9001|127\.0\.0\.1:9001|-port 9001|<port>9001</port>|<param-value>9001</param-value>' \
    "$SRV" --exclude-dir=logs --exclude-dir=jackrabbit 2>/dev/null || true)
  [ -z "$hits" ] || { echo "$hits" >&2; fail "HSQLDB is still reached on 9001 (above): refusing to start"; }
  grep -q "^fully-qualified-server-url=http://localhost:$PORT/pentaho/$" "$SRV/pentaho-solutions/system/server.properties" \
    || fail "server.properties: fully-qualified-server-url not moved"
  # the bundled Tray and its worker (CWDI-330), when the zip has them
  local tray="$SRV/tray/bundled.properties"
  if [ -f "$tray" ]; then
    sed -i.bak -e "s/^tray.port=.*/tray.port=$TRAY_PORT/" -e "s/^worker.port=.*/worker.port=$WORKER_PORT/" \
      -e "s/^worker.heap=.*/worker.heap=$WORKER_HEAP/" "$tray"
    rm -f "$tray.bak"
    grep -q "^tray.port=$TRAY_PORT$" "$tray" && grep -q "^worker.port=$WORKER_PORT$" "$tray" || fail "tray/bundled.properties: ports not moved"
  fi
}

tomcat_pid() { pgrep -f -- "-Dcatalina.base=$SRV/tomcat" | head -1 || true; }

up() {
  local zip=${1:-} plugins=${2:-}
  [ -f "$zip" ] || fail "usage: server.sh up <pentaho-server-ce zip> [<folder of plugin zips>]"
  [ ! -d "$SRV" ] || fail "$SRV exists: run server.sh down first"
  check_ports
  mkdir -p "$WORK"
  unzip -q "$zip" -d "$WORK"
  [ -d "$SRV/pentaho-solutions/system" ] || fail "no pentaho-server in $zip"
  if [ -n "$plugins" ]; then
    for p in "$plugins"/*.zip; do
      [ -e "$p" ] || continue
      echo "plugin: $(basename "$p")"
      unzip -q -o "$p" -d "$SRV/pentaho-solutions/system"
    done
  fi
  move_ports
  # the suite's own settings (CWBA-982)
  "$HERE/prepare-server.sh" "$SRV" || fail "prepare-server.sh failed"
  # E2E_PREPARE: a command run with the server folder before the start, e.g. e2e-sso/prepare-server.sh (CWBA-974)
  if [ -n "${E2E_PREPARE:-}" ]; then
    eval "$E2E_PREPARE \"\$SRV\"" || fail "E2E_PREPARE failed"
  fi
  local logs="$SRV/tomcat/logs" i pid
  export JAVA_XMS=1024m JAVA_XMX=${JAVA_XMX:-4096m}
  ( cd "$SRV" && ./start-pentaho.sh >/dev/null )
  for (( i = 0; i < TIMEOUT; i += 5 )); do
    sleep 5
    pid=$(tomcat_pid); [ -z "$pid" ] || echo "$pid" > "$PIDFILE"
    if grep -q 'Context \[/pentaho\] startup failed\|One or more listeners failed to start' "$logs/catalina.out" 2>/dev/null; then
      tail -60 "$logs/catalina.out" >&2; fail "the server failed to start (above); run server.sh down"
    fi
    if grep -q 'Server startup in' "$logs/catalina.out" 2>/dev/null \
      && grep -qE 'Helix BI Platform started in|The system has finished initializing' "$logs/pentaho.log" 2>/dev/null; then
      break
    fi
  done
  (( i < TIMEOUT )) || fail "the server did not start within ${TIMEOUT}s; run server.sh down"
  # the sample content is imported in the background after the start; the importer renames each zip when done
  for (( i = 0; i < 300; i += 2 )); do
    compgen -G "$SRV/pentaho-solutions/system/default-content/*.zip" >/dev/null || break
    sleep 2
  done
  echo "server up: http://localhost:$PORT/pentaho (Tomcat PID $(cat "$PIDFILE"))"
  echo "run:  HELIX_URL=http://localhost:$PORT npm run e2e:suite"
}

down() {
  local pid="" p i
  # the bundled worker and Tray: the launcher stops only the processes it started
  if [ -f "$SRV/tray/lib/helix-tray-launcher.jar" ]; then
    java -jar "$SRV/tray/lib/helix-tray-launcher.jar" stop "$SRV" >/dev/null 2>&1 || echo "server.sh: the Tray launcher's stop failed; checking the ports" >&2
  fi
  [ -f "$PIDFILE" ] && pid=$(cat "$PIDFILE")
  [ -n "$pid" ] || pid=$(tomcat_pid)
  if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
    # only this server's Tomcat: its command line names this folder
    ps -p "$pid" -o command= | grep -q -- "-Dcatalina.base=$SRV/tomcat" || fail "PID $pid is not this server's Tomcat; not stopping it"
    kill -TERM "$pid"
    for (( i = 0; i < 120; i += 2 )); do kill -0 "$pid" 2>/dev/null || break; sleep 2; done
    if kill -0 "$pid" 2>/dev/null; then kill -KILL "$pid"; sleep 2; fi
    echo "stopped Tomcat PID $pid"
  fi
  for p in "$PORT" "$SHUTDOWN_PORT" "$HSQLDB_PORT" "$TRAY_PORT" "$WORKER_PORT"; do ! listening "$p" || fail "port $p still listens after the stop"; done
  rm -rf "$WORK"
  echo "deleted $WORK"
}

status() {
  local pid
  pid=$(tomcat_pid)
  if [ -n "$pid" ]; then echo "running: PID $pid, http://localhost:$PORT/pentaho"; else echo "not running"; fi
}

case "${1:-}" in
  up) shift; up "$@" ;;
  down) down ;;
  status) status ;;
  *) fail "usage: server.sh up <zip> [<plugins folder>] | status | down" ;;
esac
