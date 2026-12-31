#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWDI-392: the bundled worker under its own account, as a systemd service, in a throwaway Ubuntu container.
#
#   ci-worker-service.sh <server folder or pentaho-server-ce zip> [launcher jar]
#
# The server folder (or the zip's pentaho-server) is copied into the container; with a launcher jar, that jar and
# this checkout's tray/ files (service scripts, bundled.properties, README) replace the server's. Then, in the container:
#  1. the install script refuses without setfacl, and with the bundled Tray running;
#  2. it installs: worker account, service, server folder closed to others, worker.account=separate;
#  3. the launcher (as the server's account) starts Tray and writes the worker's kit, without the admin or submit token;
#  4. the service starts the worker as helix-worker; Tray approves it ("bundled setup");
#  5. as helix-worker, the server's settings, tray/data, bundled.properties and the listing of system/ are refused,
#     while the Kettle libraries and an installed plugin's connectors/ are readable;
#  6. a pipeline run as helix-worker in the service's sandbox writes into the worker's state/ and can't write into the
#     server folder;
#  7. systemctl stop ends the worker by itself (no kill), --refresh grants a connector plugin installed later, and
#     --uninstall removes the service, the account and its access lists.
# Nothing here uses the server's credentials; Tomcat doesn't start. Tray is asked with its own admin token, as root.
set -uo pipefail

if [ "${1:-}" = inner ]; then
  # ---------------------------------------------------------------- in the container, as root
  SRV=/opt/pentaho-server
  T=$SRV/tray
  fail() {
    echo "::error title=Worker service::$*"
    tail -n 40 "$T/logs/launcher.log" "$T/worker-service/state/logs/worker.log" 2>/dev/null
    journalctl -u helix-tray-worker --no-pager -n 40 2>/dev/null
    exit 1
  }
  ok() { echo "ok: $*"; }
  setting() { sed -n "s/^$1=//p" "$T/bundled.properties" | tail -n 1; }
  as_worker() { sudo -u helix-worker "$@"; }
  refused() { as_worker "$@" >/dev/null 2>&1 && fail "helix-worker could: $*"; ok "refused: $*"; }
  allowed() { as_worker "$@" >/dev/null 2>&1 || fail "helix-worker couldn't: $*"; ok "allowed: $*"; }
  TRAY_PORT=$(setting tray.port); TRAY_PORT=${TRAY_PORT:-8099}
  WORKER_PORT=$(setting worker.port); WORKER_PORT=${WORKER_PORT:-8098}
  secret() { sed -n "s/^$1=//p" "$T/data/secrets.properties"; }
  worker() { curl -sf -H "Authorization: Bearer $(secret admin-token)" "http://127.0.0.1:$TRAY_PORT/api/v1/workers/helix-bundled-worker"; }

  # A server as a customer runs it: its own account, readable by others (as an unzip leaves it), one connector plugin
  useradd -m pentaho
  P=$SRV/pentaho-solutions/system/connector-demo
  mkdir -p "$P/connectors/demo/lib"
  echo '{"id":"demo"}' > "$P/connectors/demo/connector.json"
  echo 'private' > "$P/plugin.xml"
  echo 'sums' > "$P/.helix-files.sha256"
  chown -R pentaho:pentaho "$SRV"
  chmod -R o+rX "$SRV"

  # 1. refusals
  mv /usr/bin/setfacl /usr/bin/setfacl.off
  out=$("$T/service/install-worker-service.sh" 2>&1) && fail "installed without setfacl"
  grep -q "setfacl is missing" <<< "$out" || fail "no clear message without setfacl: $out"
  mv /usr/bin/setfacl.off /usr/bin/setfacl
  ok "refused without setfacl"

  # 2. install
  "$T/service/install-worker-service.sh" || fail "the install script failed"
  grep -q '^worker.account=separate$' "$T/bundled.properties" || fail "worker.account=separate wasn't set"
  [ "$(stat -c %A "$SRV" | cut -c8-10)" = "---" ] || fail "the server folder is still open to others"
  [ "$(stat -c %a "$T/worker-service/env")" = 2750 ] || fail "env/ isn't 2750"
  [ "$(stat -c %U "$T/worker-service/state")" = helix-worker ] || fail "state/ isn't the worker's"
  id helix-worker >/dev/null || fail "no helix-worker account"
  systemctl cat helix-tray-worker | grep -q '^User=helix-worker$' || fail "the service doesn't run as helix-worker"
  ok "installed"

  # 3. the launcher, as the server's account: Tray and the kit
  sudo -u pentaho bash -c "cd $SRV && nohup java -jar tray/lib/helix-tray-launcher.jar run $SRV >/dev/null 2>&1 &"
  for _ in $(seq 1 120); do grep -q '^state=running' "$T/status.properties" 2>/dev/null && break; sleep 1; done
  grep -q '^state=running' "$T/status.properties" || fail "the bundled Tray didn't run: $(cat "$T/status.properties" 2>/dev/null)"
  K=$T/worker-service/env/worker.properties
  [ "$(stat -c '%a %G' "$K")" = "640 helix-worker" ] || fail "worker.properties is $(stat -c '%a %G' "$K")"
  grep -qF "$(secret registration-token)" "$K" || fail "the kit has no registration token"
  grep -qF "$(secret admin-token)" "$K" && fail "the kit holds Tray's admin token"
  grep -qF "$(secret submit-token)" "$K" && fail "the kit holds the submit token"
  grep -qx connector-demo "$T/worker-service/env/connector-plugins.txt" || fail "the kit doesn't list connector-demo"
  ok "kit written without the admin and submit tokens"
  "$T/service/install-worker-service.sh" >/dev/null 2>&1 && fail "installed again with the bundled Tray running"
  ok "refused while the bundled Tray runs"

  # 4. the service
  systemctl start helix-tray-worker || fail "the service didn't start"
  for _ in $(seq 1 180); do
    w=$(worker) && [ "$(jq -r .state <<< "$w")" = ONLINE ] && [ "$(jq -r .serverRuns.state <<< "$w")" = approved ] && break
    sleep 1
  done
  [ "$(jq -r .serverRuns.state <<< "${w:-{\}}")" = approved ] || fail "the worker service wasn't online and approved within 180 s"
  [ "$(jq -r .serverRuns.approvedBy <<< "$w")" = "bundled setup" ] || fail "not approved by the bundled setup"
  pgrep -u helix-worker -f org.pentaho.di.www.Carte >/dev/null || fail "Carte doesn't run as helix-worker"
  pgrep -u pentaho -f org.pentaho.di.www.Carte >/dev/null && fail "a worker runs as the server's account too"
  ps -eo args | grep -F -e "$(secret admin-token)" -e "$(secret registration-token)" | grep -vq grep && fail "a token is on a command line"
  ok "worker online and approved, as helix-worker"

  # 5. what the worker's account may read
  refused cat "$SRV/pentaho-solutions/system/server.properties"
  refused cat "$SRV/pentaho-solutions/system/security.properties"
  refused cat "$T/data/secrets.properties"
  refused cat "$T/bundled.properties"
  refused ls "$SRV/pentaho-solutions/system"
  refused cat "$P/plugin.xml"
  refused ls "$SRV"
  allowed cat "$P/connectors/demo/connector.json"
  allowed ls "$SRV/tomcat/webapps/pentaho/WEB-INF/lib"
  allowed cat "$K"

  # 6. a real pipeline as helix-worker, in the service's sandbox: it may write into state/, not into the server
  S=$T/worker-service/state
  ktr() { # Generate rows -> Text file output to $2
    cat > "$1" <<EOF
<transformation><info><name>cwdi392</name></info>
<order><hop><from>rows</from><to>out</to><enabled>Y</enabled></hop></order>
<step><name>rows</name><type>RowGenerator</type><copies>1</copies><limit>3</limit>
<fields><field><name>greeting</name><type>String</type><nullif>hello</nullif><length>-1</length><precision>-1</precision></field></fields></step>
<step><name>out</name><type>TextFileOutput</type><copies>1</copies><separator>;</separator><header>Y</header><format>UNIX</format>
<file><name>$2</name><extention>txt</extention><create_parent_folder>N</create_parent_folder></file>
<fields><field><name>greeting</name><type>String</type></field></fields></step>
</transformation>
EOF
    chown helix-worker:helix-worker "$1"
  }
  ktr "$S/good.ktr" "$S/out"
  ktr "$S/bad.ktr" "$SRV/pentaho-solutions/system/written-by-a-pipeline"
  CP="$SRV/tomcat/webapps/pentaho/WEB-INF/classes:$SRV/tomcat/webapps/pentaho/WEB-INF/lib/*:$T/worker/lib/*"
  pan() {
    systemd-run --quiet --wait --collect --pipe -p User=helix-worker -p ProtectSystem=strict -p "ReadWritePaths=$S" \
      -p PrivateTmp=yes -p NoNewPrivileges=yes -E "KETTLE_HOME=$S/home" \
      "$(readlink -f "$(command -v java)")" -Xmx512m -cp "$CP" \
      "-DKETTLE_PLUGIN_BASE_FOLDERS=$SRV/pentaho-solutions/system/pipelines/plugins,$T/worker/plugins" \
      org.pentaho.di.pan.Pan "-file=$1" -level=Basic -norep
  }
  pan "$S/good.ktr" > "$S/good.log" 2>&1 || { tail -n 30 "$S/good.log"; fail "the pipeline couldn't write into the worker's state/"; }
  [ "$(stat -c %U "$S/out.txt" 2>/dev/null)" = helix-worker ] || { tail -n 30 "$S/good.log"; fail "the pipeline's file isn't there"; }
  grep -q hello "$S/out.txt" || fail "the pipeline's file has no rows"
  pan "$S/bad.ktr" > "$S/bad.log" 2>&1 && [ -e "$SRV/pentaho-solutions/system/written-by-a-pipeline.txt" ] \
    && fail "a pipeline wrote into the server folder"
  [ -e "$SRV/pentaho-solutions/system/written-by-a-pipeline.txt" ] && fail "a pipeline wrote into the server folder"
  ok "a pipeline writes into state/ and can't write into the server"

  # 7. stop, refresh, uninstall
  started=$(date +%s)
  systemctl stop helix-tray-worker
  [ "$(systemctl show -p Result --value helix-tray-worker)" = success ] || fail "the stop wasn't clean: $(systemctl show -p Result --value helix-tray-worker)"
  [ $(( $(date +%s) - started )) -lt $(( $(setting worker.stop-wait-seconds || echo 60) + 30 )) ] || fail "the stop took the whole timeout"
  pgrep -u helix-worker -f org.pentaho.di.www.Carte >/dev/null && fail "Carte still runs after the stop"
  journalctl -u helix-tray-worker --no-pager | grep -qE "timed out|Killing process" && fail "the stop had to kill the worker"
  ok "stopped by itself"

  mkdir -p "$SRV/pentaho-solutions/system/connector-later/connectors/later"
  echo '{"id":"later"}' > "$SRV/pentaho-solutions/system/connector-later/connectors/later/connector.json"
  chown -R pentaho:pentaho "$SRV/pentaho-solutions/system/connector-later"
  refused cat "$SRV/pentaho-solutions/system/connector-later/connectors/later/connector.json"
  "$T/service/install-worker-service.sh" --refresh >/dev/null || fail "--refresh failed"
  grep -qx connector-later "$T/worker-service/env/connector-plugins.txt" || fail "--refresh didn't add connector-later to the worker's list"
  [ "$(stat -c '%a %G' "$T/worker-service/env/connector-plugins.txt")" = "640 helix-worker" ] || fail "the list isn't 640 for the worker's group"
  allowed cat "$SRV/pentaho-solutions/system/connector-later/connectors/later/connector.json"

  sudo -u pentaho java -jar "$T/lib/helix-tray-launcher.jar" stop "$SRV" >/dev/null 2>&1
  "$T/service/install-worker-service.sh" --uninstall || fail "--uninstall failed"
  [ -e /etc/systemd/system/helix-tray-worker.service ] && fail "the service is still installed"
  id helix-worker >/dev/null 2>&1 && fail "helix-worker still exists"
  getfacl -R -p "$SRV" 2>/dev/null | grep -q 'helix-worker' && fail "access lists for helix-worker are left"
  grep -q '^worker.account=server$' "$T/bundled.properties" || fail "worker.account wasn't set back to server"
  [ -e "$T/worker-service" ] && fail "the kit is left"
  ok "uninstalled"
  echo "Worker service: all checks passed."
  exit 0
fi

# ------------------------------------------------------------------ on the host
SOURCE=${1:?server folder or zip}
LAUNCHER=${2:-}
HERE=$(cd "$(dirname "$0")/.." && pwd)
WORK=$(mktemp -d)
NAME=helix-worker-service-$$
trap 'docker rm -f "$NAME" >/dev/null 2>&1; rm -rf "$WORK"' EXIT
fail() { echo "::error title=Worker service::$*"; exit 1; }

if [ -d "$SOURCE" ]; then
  mkdir -p "$WORK/pentaho-server"
  # without runtime state: no tokens, logs or Tray data of that server
  tar -C "$SOURCE" --exclude ./tray/data --exclude ./tray/logs --exclude ./tray/status.properties \
    --exclude ./tray/worker-service --exclude ./tomcat/logs --exclude ./tomcat/temp --exclude ./tomcat/work \
    -cf - . | tar -C "$WORK/pentaho-server" -xf - || fail "can't copy $SOURCE"
else
  unzip -q "$SOURCE" -d "$WORK" || fail "can't unzip $SOURCE"
fi
SRV=$WORK/pentaho-server
if [ -n "$LAUNCHER" ]; then
  cp "$LAUNCHER" "$SRV/tray/lib/helix-tray-launcher.jar"
  R=$HERE/assemblies/pentaho-server/src/main/resources/biserver/tray
  mkdir -p "$SRV/tray/service"
  cp "$R/service/"* "$SRV/tray/service/"
  chmod 755 "$SRV/tray/service/"*.sh
  cp "$R/README.txt" "$SRV/tray/README.txt"
  # the server's own ports stay; worker.account is the install script's
  grep -q '^worker.account=' "$SRV/tray/bundled.properties" || printf '\nworker.account=server\n' >> "$SRV/tray/bundled.properties"
fi

docker build -q -t helix-worker-service-test - >/dev/null <<'EOF' || fail "the test image can't be built"
FROM ubuntu:24.04
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends systemd systemd-sysv \
    openjdk-21-jre-headless acl sudo curl jq iproute2 procps dbus && rm -rf /var/lib/apt/lists/*
STOPSIGNAL SIGRTMIN+3
CMD ["/sbin/init"]
EOF
docker run -d --name "$NAME" --privileged --cgroupns=host -v /sys/fs/cgroup:/sys/fs/cgroup:rw --tmpfs /run \
  --tmpfs /run/lock helix-worker-service-test >/dev/null || fail "the container can't start"
for _ in $(seq 1 30); do docker exec "$NAME" systemctl is-system-running 2>/dev/null | grep -qE 'running|degraded' && break; sleep 1; done
docker cp "$SRV" "$NAME:/opt/pentaho-server" >/dev/null || fail "can't copy the server into the container"
docker cp "$0" "$NAME:/ci-worker-service.sh" >/dev/null
docker exec "$NAME" bash /ci-worker-service.sh inner
