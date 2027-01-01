#!/bin/sh
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
#
# CWDI-392: runs the bundled Tray worker under an account of its own, as a systemd service, so a pipeline can't read
# the server's settings or Tray's tokens. Run once as root, with the server stopped:
#
#   sudo tray/service/install-worker-service.sh             set it up (or again, after moving the server)
#   sudo tray/service/install-worker-service.sh --refresh   after installing a connector plugin: let the worker read it
#   sudo tray/service/install-worker-service.sh --uninstall back to the worker running as the server's account
#
# Options: --user NAME (default helix-worker), --java PATH (default: the java on PATH), --server FOLDER (default: the
# server folder this script is in). See docs/bundled-tray.md, "Run the worker under its own account".
set -eu

ACTION=install
WORKER_USER=helix-worker
JAVA_BIN=
SERVER=$(cd "$(dirname "$0")/../.." && pwd)
UNIT=helix-tray-worker.service

while [ $# -gt 0 ]; do
  case "$1" in
    --uninstall) ACTION=uninstall ;;
    --refresh) ACTION=refresh ;;
    --user) WORKER_USER=$2; shift ;;
    --java) JAVA_BIN=$2; shift ;;
    --server) SERVER=$(cd "$2" && pwd); shift ;;
    -h|--help) sed -n '4,14p' "$0"; exit 0 ;;
    *) echo "Unknown option $1" >&2; exit 2 ;;
  esac
  shift
done

die() { echo "install-worker-service: $*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || die "run it as root (sudo)"
[ -f "$SERVER/tray/lib/helix-tray-launcher.jar" ] || die "$SERVER has no bundled Tray (tray/lib/helix-tray-launcher.jar)"
command -v setfacl >/dev/null 2>&1 || die "setfacl is missing: install the acl package (apt install acl / dnf install acl)"
command -v systemctl >/dev/null 2>&1 || die "systemctl is missing: this script needs systemd"

SETTINGS="$SERVER/tray/bundled.properties"
KIT="$SERVER/tray/worker-service"
SERVER_USER=$(stat -c %U "$SERVER")
[ "$SERVER_USER" != root ] || die "$SERVER belongs to root; run the server under its own account first"

setting() { # bundled.properties value, or the default
  v=$(sed -n "s/^[[:space:]]*$1[[:space:]]*=[[:space:]]*\\([^[:space:]]*\\).*/\\1/p" "$SETTINGS" 2>/dev/null | tail -n 1)
  echo "${v:-$2}"
}

set_account() { # worker.account=server|separate in bundled.properties
  if grep -q '^[[:space:]]*worker\.account[[:space:]]*=' "$SETTINGS" 2>/dev/null; then
    sed -i "s/^[[:space:]]*worker\\.account[[:space:]]*=.*/worker.account=$1/" "$SETTINGS"
  else
    printf '\n# CWDI-392: server (the worker runs as this account) or separate (its own service and account)\nworker.account=%s\n' "$1" >> "$SETTINGS"
  fi
}

listening() { # true when something listens on 127.0.0.1:$1
  command -v ss >/dev/null 2>&1 && ss -ltnH "sport = :$1" 2>/dev/null | grep -q .
}

# --- what the worker may read: read-only, nothing else of the server ---

traverse() { # the worker may pass through these folders, not list them
  for d in "$@"; do [ -d "$d" ] && setfacl -m "u:$WORKER_USER:--x" "$d"; done
  return 0
}

readable() { # the worker may read these trees, and what is added to them later
  for d in "$@"; do
    [ -e "$d" ] || continue
    setfacl -R -m "u:$WORKER_USER:rX" "$d"
    [ -d "$d" ] && find "$d" -type d -exec setfacl -d -m "u:$WORKER_USER:rX" {} +
  done
  return 0
}

grant() {
  WEBINF="$SERVER/tomcat/webapps/pentaho/WEB-INF"
  SYSTEM="$SERVER/pentaho-solutions/system"
  traverse "$SERVER" "$SERVER/tomcat" "$SERVER/tomcat/webapps" "$SERVER/tomcat/webapps/pentaho" "$WEBINF" \
    "$SERVER/tomcat/lib" "$SERVER/pentaho-solutions" "$SYSTEM" "$SYSTEM/pipelines" "$SERVER/tray" "$SERVER/tray/lib" \
    "$SERVER/plugin-manager" "$SERVER/plugin-manager/lib"
  # CWDI-636: the Plugin Manager's command line, which the worker keeps its plugins in step with
  readable "$WEBINF/lib" "$WEBINF/classes" "$SERVER/tray/worker" "$SYSTEM/pipelines/plugins" \
    "$SERVER/tray/lib/helix-tray-launcher.jar" "$SERVER/plugin-manager/lib/helix-plugins.jar"
  # the database drivers Tomcat has, as the launcher puts them on the worker's class path
  for jar in "$SERVER"/tomcat/lib/hsqldb*.jar "$SERVER"/tomcat/lib/postgresql*.jar "$SERVER"/tomcat/lib/mysql-connector*.jar; do
    [ -f "$jar" ] && setfacl -m "u:$WORKER_USER:r" "$jar"
  done
  # each installed connector plugin: its connectors/ and its checksums, never the rest of the plugin
  for plugin in "$SYSTEM"/*/; do
    plugin=${plugin%/}
    [ -d "$plugin/connectors" ] || continue
    traverse "$plugin"
    readable "$plugin/connectors"
    [ -f "$plugin/.helix-files.sha256" ] && setfacl -m "u:$WORKER_USER:r" "$plugin/.helix-files.sha256"
  done
  return 0
}

ungrant() { # every access list entry of the worker's account under the server folder
  setfacl -R -x "u:$WORKER_USER" "$SERVER" 2>/dev/null || true
  find "$SERVER" -type d -exec setfacl -d -x "u:$WORKER_USER" {} + 2>/dev/null || true
}

kit() { # env/: the launcher writes, the worker reads; state/: the worker's own
  mkdir -p "$KIT/env" "$KIT/state"
  chown "$SERVER_USER:$WORKER_USER" "$KIT" "$KIT/env"
  chmod 0750 "$KIT"
  chmod 2750 "$KIT/env" # new files keep the worker's group
  find "$KIT/env" -mindepth 1 -exec chown "$SERVER_USER:$WORKER_USER" {} +
  chown -R "$WORKER_USER:$WORKER_USER" "$KIT/state"
  chmod 0700 "$KIT/state"
}

plugin_list() { # the plugins the worker looks at, as the launcher writes them at each start (CWDI-392)
  list="$KIT/env/connector-plugins.txt"
  for p in "$SERVER"/pentaho-solutions/system/*/; do
    p=${p%/}
    [ -d "$p/connectors" ] && basename "$p"
  done | LC_ALL=C sort > "$list.tmp"
  chown "$SERVER_USER:$WORKER_USER" "$list.tmp"
  chmod 0640 "$list.tmp"
  mv -f "$list.tmp" "$list"
}

unit() {
  stop_wait=$(setting worker.stop-wait-seconds 60)
  cat > "/etc/systemd/system/$UNIT" <<EOF
# Written by $SERVER/tray/service/install-worker-service.sh (CWDI-392)
[Unit]
Description=Helix bundled Tray worker
After=network.target

[Service]
User=$WORKER_USER
Group=$WORKER_USER
ExecStart=$JAVA_BIN -jar $SERVER/tray/lib/helix-tray-launcher.jar worker $SERVER
# SIGTERM to the launcher only: it asks Carte to stop and lets running pipelines finish (worker.stop-wait-seconds)
KillMode=mixed
KillSignal=SIGTERM
# a JVM that ends on SIGTERM exits with 143: that is the clean stop
SuccessExitStatus=143
TimeoutStopSec=$((stop_wait + 30))
Restart=on-failure
RestartSec=10
UMask=0077
NoNewPrivileges=yes
PrivateTmp=yes
ProtectSystem=strict
ReadWritePaths=$KIT/state
ProtectKernelTunables=yes
ProtectControlGroups=yes
RestrictSUIDSGID=yes

[Install]
WantedBy=multi-user.target
EOF
}

case "$ACTION" in
  install)
    if listening "$(setting tray.port 8099)" || listening "$(setting worker.port 8098)"; then
      die "the bundled Tray or worker is running; stop the server first (stop-pentaho.sh)"
    fi
    if [ -z "$JAVA_BIN" ]; then
      JAVA_BIN=$(command -v java || true)
      [ -n "$JAVA_BIN" ] || die "no java on PATH; give --java /path/to/bin/java"
    fi
    JAVA_BIN=$(readlink -f "$JAVA_BIN")
    [ -x "$JAVA_BIN" ] || die "$JAVA_BIN is not a java"
    if ! id "$WORKER_USER" >/dev/null 2>&1; then
      useradd --system --user-group --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin "$WORKER_USER"
    fi
    # the main protection: no account but the server's (and the worker's, through the grants below) reads the server
    chmod -R o-rwx "$SERVER"
    # and stays so: what the server or an upgrade adds later (a plugin, a log) is closed to others too, whatever umask
    find "$SERVER" -type d -exec setfacl -d -m o::--- {} +
    grant
    # a Java inside the server folder (a bundled JRE) must stay readable for the worker
    JAVA_HOME_DIR=$(dirname "$(dirname "$JAVA_BIN")")
    case "$JAVA_HOME_DIR" in
      "$SERVER"/*)
        d=$JAVA_HOME_DIR
        while [ "$d" != "$SERVER" ]; do d=$(dirname "$d"); traverse "$d"; done
        readable "$JAVA_HOME_DIR"
        ;;
    esac
    kit
    set_account separate
    unit
    systemctl daemon-reload
    systemctl enable "$UNIT" >/dev/null
    echo "Installed $UNIT: the worker runs as $WORKER_USER."
    echo "Start the server (start-pentaho.sh): it writes the worker's kit, then: systemctl start $UNIT"
    ;;
  refresh)
    id "$WORKER_USER" >/dev/null 2>&1 || die "$WORKER_USER doesn't exist; run the script without --refresh first"
    grant
    kit
    plugin_list
    echo "The worker can read the connectors installed now. They load at its next look (worker.connector-rescan-seconds)."
    ;;
  uninstall)
    systemctl disable --now "$UNIT" >/dev/null 2>&1 || true
    rm -f "/etc/systemd/system/$UNIT"
    systemctl daemon-reload
    ungrant
    rm -rf "$KIT"
    [ -f "$SETTINGS" ] && set_account server
    if id "$WORKER_USER" >/dev/null 2>&1; then userdel "$WORKER_USER" 2>/dev/null || true; fi
    echo "Removed $UNIT and $WORKER_USER; the worker runs as $SERVER_USER again at the next server start."
    echo "The server folder stays closed to other accounts (the install removed their access; this doesn't restore it)."
    ;;
esac
