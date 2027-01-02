#!/bin/bash
# SPDX-FileCopyrightText: 2027 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-128: a Helix server cluster on one Mac, for the Oak cluster checks (checks.py). Several copies of one
# pentaho-server-ce zip, each with its own Tomcat folder, ports and HSQLDB (hibernate, quartz), sharing one Oak document
# store in a PostgreSQL container. Nothing here touches another server: everything lives in the work folder, and
# stop/kill act on the PID listening on the node's own port.
#
#   cluster.sh setup <pentaho-server-ce zip> [nodes]   unzip once, copy per node (APFS clones), configure; nodes: 3
#   cluster.sh db-up | db-down                         start / remove the PostgreSQL container (and its data)
#   cluster.sh start <n> | stop <n> | kill <n>         start node n and wait in its logs; stop it (verified); kill -9
#   cluster.sh status                                  ports, PIDs, and Oak's cluster table
#   cluster.sh down                                    stop every node and remove the container
#   cluster.sh clean                                   down, then delete the work folder
#
# Settings (environment): CLUSTER_WORK (~/Developer/worktrees/cwba128/work), CLUSTER_PORT_BASE (28080: node n gets
# HTTP base+100n, shutdown base+100n+25, HSQLDB base+100n+1021), CLUSTER_DB_PORT (25432), CLUSTER_HEAP (1536m),
# CLUSTER_NAME (cwba128, the container is <name>-pg). The database password is made at setup and kept in the work
# folder only.
set -uo pipefail

WORK=${CLUSTER_WORK:-$HOME/Developer/worktrees/cwba128/work}
BASE=${CLUSTER_PORT_BASE:-28080}
DB_PORT=${CLUSTER_DB_PORT:-25432}
HEAP=${CLUSTER_HEAP:-1536m}
NAME=${CLUSTER_NAME:-cwba128}
PG="$NAME-pg"
TIMEOUT=${CLUSTER_START_TIMEOUT:-900}

die() { echo "cluster.sh: $*" >&2; exit 1; }
http_port() { echo $((BASE + 100 * $1)); }
shutdown_port() { echo $((BASE + 100 * $1 + 25)); }
hsqldb_port() { echo $((BASE + 100 * $1 + 1021)); }
node_dir() { echo "$WORK/node$1/pentaho-server"; }
listening_pid() { lsof -nP -t -iTCP:"$1" -sTCP:LISTEN 2>/dev/null | head -1; }
db_password() { cat "$WORK/.db-password"; }

free_or_die() {
  local p
  for p in "$@"; do
    [ -z "$(listening_pid "$p")" ] || die "port $p is in use: pick another CLUSTER_PORT_BASE / CLUSTER_DB_PORT"
  done
}

configure_node() {
  local n=$1 d; d=$(node_dir "$1")
  local http shut hsql; http=$(http_port "$n"); shut=$(shutdown_port "$n"); hsql=$(hsqldb_port "$n")
  sed -i '' -e "s/port=\"8080\"/port=\"$http\"/" -e "s/port=\"8005\"/port=\"$shut\"/" "$d/tomcat/conf/server.xml"
  # no AJP connector on a test node
  sed -i '' -e 's#^\( *\)<Connector \(.*\)protocol="AJP/1.3"\(.*\)/>#\1<!-- cwba128 \2\3 -->#' "$d/tomcat/conf/server.xml"
  local webxml="$d/tomcat/webapps/pentaho/WEB-INF/web.xml"
  sed -i '' -e "/<param-name>hsqldb-port<\/param-name>/{n;s#<param-value>[0-9]*</param-value>#<param-value>$hsql</param-value>#;}" "$webxml"
  grep -A1 '<param-name>hsqldb-port</param-name>' "$webxml" | grep -q "<param-value>$hsql</param-value>" || die "node $n: hsqldb-port not set"
  # every request is refused unless the server's own URL names this port (helix-security-web)
  local sp="$d/pentaho-solutions/system/server.properties"
  sed -i '' -e "s#^fully-qualified-server-url=.*#fully-qualified-server-url=http://localhost:$http/pentaho/#" \
    -e "s#^alternative-fully-qualified-server-urls=.*#alternative-fully-qualified-server-urls=http://127.0.0.1:$http/pentaho/#" "$sp"
  grep -q "^fully-qualified-server-url=http://localhost:$http/pentaho/" "$sp" || die "node $n: server.properties URL not set"
  # the repository: Oak's document store in the shared database, this node's cluster id
  local props="$d/pentaho-solutions/system/repository.spring.properties"
  sed -i '' -e 's/^oak.store=.*/oak.store=document/' -e "s/^#*oak.clusterId=.*/oak.clusterId=$n/" "$props"
  grep -q "^oak.clusterId=$n$" "$props" && grep -q '^oak.store=document$' "$props" || die "node $n: repository settings not set"
  python3 - "$d/tomcat/webapps/pentaho/META-INF/context.xml" "$DB_PORT" "$(db_password)" <<'PY' || die "node $n: context.xml"
import re, sys
path, port, password = sys.argv[1:]
xml = open(path).read()
m = re.search(r'<Resource\s[^>]*name="jdbc/jackrabbit"[^>]*/>', xml, re.S)
if not m:
    sys.exit("no jdbc/jackrabbit resource")
res = m.group(0)
for attr, value in (("driverClassName", "org.postgresql.Driver"),
                    ("url", f"jdbc:postgresql://127.0.0.1:{port}/oak"),
                    ("username", "oak"), ("password", password),
                    ("validationQuery", "select 1")):
    if re.search(rf'\b{attr}="[^"]*"', res):
        res = re.sub(rf'\b{attr}="[^"]*"', f'{attr}="{value}"', res)
    else:
        res = res.replace("/>", f' {attr}="{value}"/>', 1)
open(path, "w").write(xml.replace(m.group(0), res))
PY
  ls "$d"/tomcat/lib/postgresql-*.jar >/dev/null 2>&1 || die "node $n: no PostgreSQL driver in tomcat/lib"
  # Oak's cluster messages (lease, recovery) into pentaho.log: the shipped log4j2 keeps most loggers quiet
  local l4j="$d/tomcat/webapps/pentaho/WEB-INF/classes/log4j2.xml"
  if [ -f "$l4j" ] && ! grep -q 'oak.plugins.document' "$l4j"; then
    sed -i '' -e 's#<Loggers>#<Loggers>\
    <Logger name="org.apache.jackrabbit.oak.plugins.document" level="INFO"/>#' "$l4j"
  fi
  # Tomcat only: the bundled Tray would take its own ports on every node
  [ -f "$d/tray/lib/helix-tray-launcher.jar" ] && mv "$d/tray/lib/helix-tray-launcher.jar" "$d/tray/lib/helix-tray-launcher.jar.off"
  echo "node $n: $d  http $http  shutdown $shut  hsqldb $hsql  clusterId $n"
}

setup() {
  local zip=$1 nodes=${2:-3} n
  [ -f "$zip" ] || die "no zip: $zip"
  [ -e "$WORK/node1" ] && die "$WORK already has nodes: run clean first"
  for n in $(seq 1 "$nodes"); do free_or_die "$(http_port "$n")" "$(shutdown_port "$n")" "$(hsqldb_port "$n")"; done
  mkdir -p "$WORK" && echo "$nodes" > "$WORK/.nodes"
  [ -f "$WORK/.db-password" ] || { openssl rand -hex 16 > "$WORK/.db-password"; chmod 600 "$WORK/.db-password"; }
  rm -rf "$WORK/base" && mkdir -p "$WORK/base" && unzip -q "$zip" -d "$WORK/base" || die "cannot unzip $zip"
  for n in $(seq 1 "$nodes"); do
    mkdir -p "$WORK/node$n"
    cp -cR "$WORK/base/pentaho-server" "$WORK/node$n/" 2>/dev/null || cp -R "$WORK/base/pentaho-server" "$WORK/node$n/"
    configure_node "$n"
  done
  rm -rf "$WORK/base"
}

db_up() {
  [ -f "$WORK/.db-password" ] || die "run setup first"
  if docker ps -a --format '{{.Names}}' | grep -qx "$PG"; then docker start "$PG" >/dev/null; else
    free_or_die "$DB_PORT"
    # collation C (byte order), as the admin guide asks for Oak on PostgreSQL
    docker run -d --name "$PG" -p "127.0.0.1:$DB_PORT:5432" -e POSTGRES_USER=oak -e POSTGRES_DB=oak \
      -e POSTGRES_PASSWORD="$(db_password)" -e POSTGRES_INITDB_ARGS="--locale=C --encoding=UTF8" \
      postgres:16 >/dev/null || die "docker run failed"
  fi
  for _ in $(seq 1 60); do docker exec "$PG" pg_isready -U oak -d oak >/dev/null 2>&1 && { echo "db: $PG on 127.0.0.1:$DB_PORT"; return; }; sleep 1; done
  die "PostgreSQL did not become ready"
}

db_down() { docker rm -f -v "$PG" >/dev/null 2>&1; docker ps -a --format '{{.Names}}' | grep -qx "$PG" && die "container $PG still there"; echo "db: removed"; }

start_node() {
  local n=$1 d; d=$(node_dir "$n"); [ -d "$d" ] || die "no node $n"
  local http; http=$(http_port "$n")
  [ -z "$(listening_pid "$http")" ] || die "node $n: port $http already has a listener"
  local logs="$d/tomcat/logs" before started
  local up='Helix BI Platform started in|The system has finished initializing'
  local failed='Context \[/pentaho\] startup failed|One or more listeners failed to start' failed_before
  before=$(count 'Server startup in' "$logs/catalina.out"); started=$(count "$up" "$logs/pentaho.log")
  failed_before=$(count "$failed" "$logs/catalina.out")
  ( cd "$d" && JAVA_XMS=512m JAVA_XMX=$HEAP nohup perl -MPOSIX -e 'POSIX::setsid(); exec @ARGV' ./start-pentaho.sh >/dev/null 2>&1 </dev/null & )
  # readiness from the logs only: requests with credentials during start-up can lock the admin account
  local t0=$SECONDS
  while (( SECONDS - t0 < TIMEOUT )); do
    if [ "$(count "$failed" "$logs/catalina.out")" -gt "$failed_before" ]; then
      die "node $n: the webapp failed to start (see $logs/catalina.out)"
    fi
    if [ "$(count 'Server startup in' "$logs/catalina.out")" -gt "$before" ] \
       && [ "$(count "$up" "$logs/pentaho.log")" -gt "$started" ]; then
      echo "node $n: up on :$http (pid $(listening_pid "$http"), $((SECONDS - t0)) s)"; return 0
    fi
    sleep 3
  done
  die "node $n: not started within ${TIMEOUT}s"
}

# how many lines of $2 match the pattern $1 (0 when the file is not there yet)
count() { local c; c=$(grep -cE "$1" "$2" 2>/dev/null); echo "${c:-0}"; }

wait_gone() { local pid=$1 s=$2; for _ in $(seq 1 "$s"); do kill -0 "$pid" 2>/dev/null || return 0; sleep 1; done; return 1; }

stop_node() {
  local n=$1 d pid; d=$(node_dir "$n"); pid=$(listening_pid "$(http_port "$n")")
  [ -n "$pid" ] || { echo "node $n: not running"; return 0; }
  ( cd "$d" && ./stop-pentaho.sh >/dev/null 2>&1 )
  wait_gone "$pid" 60 || { kill -TERM "$pid"; wait_gone "$pid" 30; } || { kill -KILL "$pid"; wait_gone "$pid" 10; } \
    || die "node $n: pid $pid will not stop"
  echo "node $n: stopped (pid $pid gone)"
}

kill_node() {
  local n=$1 pid; pid=$(listening_pid "$(http_port "$n")")
  [ -n "$pid" ] || die "node $n: not running"
  kill -KILL "$pid"; wait_gone "$pid" 10 || die "node $n: pid $pid survived kill -9"
  echo "node $n: killed (pid $pid)"
}

status() {
  local n nodes; nodes=$(cat "$WORK/.nodes" 2>/dev/null || echo 0)
  for n in $(seq 1 "$nodes"); do echo "node $n: :$(http_port "$n") pid=$(listening_pid "$(http_port "$n")")"; done
  docker exec "$PG" psql -U oak -d oak -At -c \
    "select id, data from oak_clusternodes order by id" 2>/dev/null | cut -c1-400 || echo "db: not running"
}

down() {
  local n nodes; nodes=$(cat "$WORK/.nodes" 2>/dev/null || echo 0)
  for n in $(seq 1 "$nodes"); do stop_node "$n"; done
  db_down
}

cmd=${1:-}; shift || true
case "$cmd" in
  setup) setup "$@" ;;
  db-up) db_up ;;
  db-down) db_down ;;
  start) start_node "$1" ;;
  stop) stop_node "$1" ;;
  kill) kill_node "$1" ;;
  status) status ;;
  down) down ;;
  clean) down; rm -rf "$WORK"; echo "removed $WORK" ;;
  *) sed -n '5,20p' "$0"; exit 2 ;;
esac
