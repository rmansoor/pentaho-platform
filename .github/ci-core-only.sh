#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-1030 (engine plugins, rule 11): a Helix server with no engine plugin, made the way an administrator would get
# one: content and schedules made while the engines were installed, then the engines taken out.
#
#   ci-core-only.sh start-a <pentaho-server-ce zip> <folder of plugins> <work folder>
#       a fresh server with its engines (the zip's Reporting and Pipelines plugins) and the plugins of the folder
#       (Analysis among them); left running for the seed (helix-console: CORE_ONLY_PHASE=seed npm run e2e:core-only)
#   ci-core-only.sh stop <work folder>
#   ci-core-only.sh start-b <work folder>
#       takes every engine plugin out of pentaho-solutions/system and starts the same server again (its repository and
#       schedules kept); left running for the tests (npm run e2e:core-only)
#   ci-core-only.sh start-c <work folder>
#       puts the engine plugins start B took out back into pentaho-solutions/system and starts the same server again;
#       left running for the reinstall tests (CORE_ONLY_PHASE=reinstall npm run e2e:core-only): everything comes back
#   ci-core-only.sh logs <work folder>
#       the server's logs since start B: no ERROR or SEVERE line, and no class of an engine missing (ClassNotFound or
#       NoClassDefFound); the first problem goes to the step summary as the blocker
#
# Like ci-oak-smoke.sh, which does the starts: start-up is watched in the logs only, and the fresh server's own
# administrator is used once it has started.
set -uo pipefail

PORT=${PENTAHO_SMOKE_PORT:-8080}
BASE="http://localhost:$PORT/pentaho"
HERE=$(cd "$(dirname "$0")" && pwd)
# the plugins that bring an engine's runtime or designer (com.crosswalkdata.platform.util.Engines)
ENGINE_PLUGINS="reporting pipelines pdi-platform-plugin analytics-studio studio-reporting studio-pipelines"
ENGINE_CLASSES='org\.pentaho\.di\.|org\.pentaho\.reporting\.(engine|platform)\.|mondrian\.|org\.olap4j\.'

fail() { echo "::error title=Core-only server::$*"; exit 1; }
summary() { [ -n "${GITHUB_STEP_SUMMARY:-}" ] && printf '%s\n' "$@" >> "$GITHUB_STEP_SUMMARY"; printf '%s\n' "$@"; }

# the plugin id a folder of pentaho-solutions/system registers, from its plugin.xml
plugin_id() { grep -o '<plugin [^>]*name="[^"]*"' "$1/plugin.xml" 2>/dev/null | head -1 | sed 's/.*name="\([^"]*\)".*/\1/'; }

registered() {
  curl -sS --fail -u admin:password -H 'Accept: application/json' "$BASE/api/plugin-manager/ids" || fail "the plugin list request failed"
}

case "${1:-}" in
  start-a)
    [ $# = 4 ] || fail "usage: ci-core-only.sh start-a <zip> <plugins> <work>"
    # CWBA-885: the Pipelines runtime plugin (system/pipelines) is expected only in a zip that has it. A pull request
    # tests the published helix-rebrand-latest zip, which may be older than the pull request.
    pipelines=""
    unzip -Z1 "$2" 2>/dev/null | grep -q '^[^/]*/pentaho-solutions/system/pipelines/plugin\.xml$' && pipelines=pipelines
    PENTAHO_SMOKE_KEEP=1 PENTAHO_SMOKE_CONSOLE=1 bash "$HERE/ci-oak-smoke.sh" "$2" "$3" "$4" \
      data-access analytics-studio studio-dashboards reporting $pipelines pdi-platform-plugin || exit 1
    summary "Start A: the server with its engines (reporting, pipelines, pdi-platform-plugin, analytics-studio) started cleanly."
    ;;

  stop)
    [ $# = 2 ] || fail "usage: ci-core-only.sh stop <work>"
    SRV="$2/pentaho-server"
    ( cd "$SRV" && ./stop-pentaho.sh >/dev/null 2>&1 )
    # wait on the server's own Tomcat process, not on its address: the port stops answering while the webapp (and its
    # repository) is still shutting down, and a start then would put two Tomcats on one repository
    for (( i = 0; i < 180; i += 3 )); do
      pgrep -f "catalina.base=$SRV/tomcat" >/dev/null || break
      sleep 3
    done
    # stop-pentaho.sh can return without stopping it: end the server's own Tomcat
    if pgrep -f "catalina.base=$SRV/tomcat" >/dev/null; then
      pkill -TERM -f "catalina.base=$SRV/tomcat"
      for (( i = 0; i < 60; i += 3 )); do pgrep -f "catalina.base=$SRV/tomcat" >/dev/null || break; sleep 3; done
      ! pgrep -f "catalina.base=$SRV/tomcat" >/dev/null || fail "the server did not stop"
    fi
    echo "Stopped"
    ;;

  start-b)
    [ $# = 2 ] || fail "usage: ci-core-only.sh start-b <work>"
    SYSTEM="$2/pentaho-server/pentaho-solutions/system"
    # kept next to the server (not deleted), so that start C can put them back as an administrator reinstalling would
    OUT="$2/engines-out"
    rm -rf "$OUT" && mkdir -p "$OUT" || fail "cannot create $OUT"
    removed=()
    for dir in "$SYSTEM"/*/; do
      id=$(plugin_id "${dir%/}")
      if [ -n "$id" ] && [[ " $ENGINE_PLUGINS " == *" $id "* ]]; then
        mv "${dir%/}" "$OUT/" && removed+=( "$id" )
      fi
    done
    [ ${#removed[@]} -ge 3 ] || fail "expected to take out the three engines' plugins, took out: ${removed[*]:-none}"
    summary "Start B: took out ${removed[*]}."
    PENTAHO_SMOKE_REUSE=1 PENTAHO_SMOKE_KEEP=1 PENTAHO_SMOKE_CONSOLE=1 bash "$HERE/ci-oak-smoke.sh" - - "$2" \
      data-access studio-dashboards || { bash "$0" logs "$2"; exit 1; }
    ids=$(registered)
    for id in $ENGINE_PLUGINS; do
      ! grep -q "\"$id\"" <<< "$ids" || fail "the engine plugin $id is still registered: $ids"
    done
    engines=$(curl -sS --fail -u admin:password -H 'Accept: application/json' "$BASE/api/helix/bootstrap" \
      | python3 -c 'import json,sys; print(" ".join("%s:%s" % (e["id"], e["runtime"]) for e in json.load(sys.stdin)["engines"]))') \
      || fail "the bootstrap request failed"
    [ "$(tr ' ' '\n' <<< "$engines" | sort | tr '\n' ' ')" = "analysis:False pipelines:False reporting:False " ] \
      || fail "the bootstrap's engines are not all missing: $engines"
    summary "Start B: started with no engine plugin; registered: $ids; engines: $engines."
    ;;

  start-c)
    # CWBA-1032/1034/1036: "Installing the plugin brings everything back"
    [ $# = 2 ] || fail "usage: ci-core-only.sh start-c <work>"
    SYSTEM="$2/pentaho-server/pentaho-solutions/system"
    OUT="$2/engines-out"
    back=()
    for dir in "$OUT"/*/; do
      [ -d "$dir" ] || continue
      id=$(plugin_id "${dir%/}")
      mv "${dir%/}" "$SYSTEM/" && back+=( "$id" )
    done
    [ ${#back[@]} -ge 3 ] || fail "expected to put back the three engines' plugins, put back: ${back[*]:-none}"
    rmdir "$OUT" 2>/dev/null
    summary "Start C: put back ${back[*]}."
    PENTAHO_SMOKE_REUSE=1 PENTAHO_SMOKE_KEEP=1 PENTAHO_SMOKE_CONSOLE=1 bash "$HERE/ci-oak-smoke.sh" - - "$2" \
      data-access studio-dashboards "${back[@]}" || { bash "$0" logs "$2"; exit 1; }
    engines=$(curl -sS --fail -u admin:password -H 'Accept: application/json' "$BASE/api/helix/bootstrap" \
      | python3 -c 'import json,sys; print(" ".join("%s:%s" % (e["id"], e["runtime"]) for e in json.load(sys.stdin)["engines"]))') \
      || fail "the bootstrap request failed"
    [ "$(tr ' ' '\n' <<< "$engines" | sort | tr '\n' ' ')" = "analysis:True pipelines:True reporting:True " ] \
      || fail "the bootstrap's engines are not all back: $engines"
    summary "Start C: started with the engine plugins back; engines: $engines."
    ;;

  logs)
    # strict (after start B): any ERROR, SEVERE or missing engine class fails. engines (after the tests): only a missing
    # engine class or an error naming an engine package fails; the tests' other errors are listed, as on any server.
    [ $# = 2 ] || [ $# = 3 ] || fail "usage: ci-core-only.sh logs <work> [strict|engines]"
    LOGS="$2/pentaho-server/tomcat/logs"
    MODE=${3:-strict}
    problems=$(
      grep -hnE '^[0-9-]+ [0-9:,]+ (ERROR|FATAL) ' "$LOGS/pentaho.log" 2>/dev/null
      grep -hn 'SEVERE' "$LOGS/catalina.out" 2>/dev/null
      grep -hnE "(ClassNotFoundException|NoClassDefFoundError)[: ]+($ENGINE_CLASSES)" "$LOGS"/*.log "$LOGS/catalina.out" 2>/dev/null
    )
    missing=$(grep -hoE "(ClassNotFoundException|NoClassDefFoundError)[: ]+($ENGINE_CLASSES)[A-Za-z0-9_.\$/]*" \
      "$LOGS"/*.log "$LOGS/catalina.out" 2>/dev/null | sort | uniq -c | sort -rn | head -20)
    if [ -z "$problems" ]; then
      summary "Logs since start B: no ERROR, no SEVERE, no engine class missing."
      exit 0
    fi
    if [ "$MODE" = engines ]; then
      # an ERROR line with the stack below it: engine-related when the next 40 lines name an engine package
      engine=$(grep -hnE -A40 '^[0-9-]+ [0-9:,]+ (ERROR|FATAL) ' "$LOGS/pentaho.log" 2>/dev/null \
        | grep -E "($ENGINE_CLASSES)" | head -5)
      if [ -z "$missing" ] && [ -z "$engine" ]; then
        summary '' '### Core-only server: errors during the tests (none from a missing engine)' '' '```' \
          "$(head -20 <<< "$problems" | cut -c1-300)" '```'
        echo "No engine class missing and no error from an engine package; other errors are in the step summary."
        exit 0
      fi
      [ -z "$engine" ] || problems="$engine"$'\n'"$problems"
    fi
    summary '' '### Core-only server: problems in the logs' '' "First blocker: \`$(head -1 <<< "$problems" | cut -c1-300)\`" ''
    [ -z "$missing" ] || summary 'Engine classes missing (count, class):' '```' "$missing" '```'
    summary 'All problem lines (first 40):' '```' "$(head -40 <<< "$problems" | cut -c1-300)" '```'
    fail "the server logged errors without its engines (see the step summary)"
    ;;

  *)
    fail "usage: ci-core-only.sh start-a|stop|start-b|start-c|logs ..."
    ;;
esac
