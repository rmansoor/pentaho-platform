#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-711: a connector plugin on a fresh Pentaho Server CE, end to end. This is point 9 of the connector design's
# testing section: what the conformance kit (helix-plugin-core, CWBA-629) can't check without a server.
#
#   1. the plugin installs with the zip's helix-plugins.sh and its connector loads    -> /api/connectors/v1/installed
#   2. Test connection with good and bad settings                                     -> data-access v2 connections/test
#   3. a saved connection on it, browsed through the server's pooled data source      -> v2 connections/{name}/tables
#   4. Mondrian runs a small cube on it                                               -> XMLA Execute
#   5. a report reads it by name, under the server's JDBC rules                       -> generatedContent as CSV
#   6. a second connector plugin, installed while the server runs, is usable with no restart (CWBA-633)
#   7. its password shows in no server log
#   Kettle (Table input and output on the connector) waits for the Kettle bridge, CWBA-624, and is reported as skipped.
#
# The connector is H2's driver packaged as a connector plugin (built here with helix-plugin-core's PackageWriter,
# unsigned, so this throwaway server sets allow-unsigned=true). The test source is an H2 TCP server started here from
# the same jar, so the connector is reached over the network as a real database would be.
#
#   ci-connector-e2e.sh <pentaho-server-ce zip> <work folder> <h2 jar>
#
# Startup is watched in the logs only (no requests with credentials while it starts: they can lock the admin
# account). Ports: PENTAHO_E2E_PORT (8080), PENTAHO_E2E_SHUTDOWN_PORT (8005), PENTAHO_E2E_HSQLDB_PORT (9001),
# PENTAHO_E2E_H2_PORT (9092).
set -uo pipefail

ZIP=$1
WORK=$2
H2_JAR=$3
HERE=$(cd "$(dirname "$0")" && pwd)/connector-e2e
PORT=${PENTAHO_E2E_PORT:-8080}
SHUTDOWN_PORT=${PENTAHO_E2E_SHUTDOWN_PORT:-8005}
HSQLDB_PORT=${PENTAHO_E2E_HSQLDB_PORT:-9001}
H2_PORT=${PENTAHO_E2E_H2_PORT:-9092}
TIMEOUT=${PENTAHO_E2E_TIMEOUT:-900}
ID=connector-h2kit
CONN=KitConnector
# a fresh password for the test database each run; the last check looks for it in the server's logs
PASSWORD="kit-$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')"

fail() { echo "::error title=Connector e2e::$*"; exit 1; }
step() { echo; echo "== $*"; }

[ -f "$H2_JAR" ] || fail "no H2 jar at $H2_JAR"
H2_JAR=$(cd "$(dirname "$H2_JAR")" && pwd)/$(basename "$H2_JAR")
rm -rf "$WORK" && mkdir -p "$WORK" || fail "cannot create $WORK"
WORK=$(cd "$WORK" && pwd)
unzip -q "$ZIP" -d "$WORK" || fail "cannot unzip $ZIP"
SRV="$WORK/pentaho-server"
SYSTEM="$SRV/pentaho-solutions/system"
LOGS="$SRV/tomcat/logs"
BASE="http://localhost:$PORT/pentaho"
[ -x "$SRV/helix-plugins.sh" ] || fail "the zip has no helix-plugins.sh (CWBA-564)"

sed -i.bak -e "s/port=\"8080\"/port=\"$PORT\"/" -e "s/port=\"8005\"/port=\"$SHUTDOWN_PORT\"/" "$SRV/tomcat/conf/server.xml"
sed -i.bak -e "s#localhost:8080#localhost:$PORT#g" "$SYSTEM/server.properties"
if [ "$HSQLDB_PORT" != 9001 ]; then
  WEBXML="$SRV/tomcat/webapps/pentaho/WEB-INF/web.xml"
  sed -i.bak -e "/<param-name>hsqldb-port<\/param-name>/{n;s#<param-value>[0-9]*</param-value>#<param-value>$HSQLDB_PORT</param-value>#;}" "$WEBXML"
  sed -i.bak -e "s#localhost:9001#localhost:$HSQLDB_PORT#g" "$SRV/tomcat/webapps/pentaho/META-INF/context.xml"
fi
printf '# the e2e test only: its test plugin is not signed\nallow-unsigned=true\n' \
  > "$SYSTEM/.plugin-manager/plugin-manager.properties" || fail "cannot write plugin-manager.properties"

# --- the test source ------------------------------------------------------------------------------------------------
step "the test source: H2 over TCP on port $H2_PORT"
java -cp "$H2_JAR" org.h2.tools.Server -tcp -tcpPort "$H2_PORT" -ifNotExists > "$WORK/h2.log" 2>&1 &
H2_PID=$!
for (( i = 0; i < 30; i++ )); do
  (exec 3<>"/dev/tcp/127.0.0.1/$H2_PORT") 2>/dev/null && break
  sleep 1
done
java -cp "$H2_JAR" org.h2.tools.RunScript -url "jdbc:h2:tcp://127.0.0.1:$H2_PORT/mem:kit;DB_CLOSE_DELAY=-1" \
  -user kit -password "$PASSWORD" -script "$HERE/fixture.sql" || fail "could not load the fixture into H2"

# --- the connector plugins -----------------------------------------------------------------------------------------
# connector_package <plugin id> <connector id> <name>: H2's driver as a connector plugin; prints the .hpk path
H2_VERSION=$(basename "$H2_JAR" .jar | sed 's/^h2-//')
connector_package() {
  local id=$1 cid=$2 name=$3 b="$WORK/build-$1"
  mkdir -p "$b/server/connectors/$cid/lib" "$WORK/packages"
  jq --arg id "$cid" --arg name "$name" '.id = $id | .name = $name' "$HERE/connector.json" \
    > "$b/server/connectors/$cid/connector.json" || return 1
  cp "$H2_JAR" "$b/server/connectors/$cid/lib/"
  printf '<plugin name="%s" title="%s"/>\n' "$id" "$name" > "$b/server/plugin.xml"
  printf '{"bomFormat":"CycloneDX","specVersion":"1.5","components":[{"type":"library","name":"h2","version":"%s"}]}\n' \
    "$H2_VERSION" > "$b/sbom.json"
  cat > "$b/helix-plugin.json" <<EOF
{"manifestVersion": 1, "id": "$id", "name": "$name", "version": "1.0.0", "vendor": "Helix",
 "kind": "server", "license": "none", "requires": {"helix": ">=1.0.0-0 <2.0.0"},
 "provides": {"connectors": ["$cid"]}}
EOF
  java -cp "$SRV/plugin-manager/lib/helix-plugins.jar" org.pentaho.helix.plugins.pkg.PackageWriter \
    --manifest "$b/helix-plugin.json" --server "$b/server" --sbom "$b/sbom.json" --out "$WORK/packages"
}

step "the connector plugin $ID"
HPK=$(connector_package "$ID" h2kit "H2 (connector e2e)") || fail "could not build the connector package"
echo "$HPK"

# --- server control -------------------------------------------------------------------------------------------------
export JAVA_XMS=1024m JAVA_XMX=${JAVA_XMX:-4096m}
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
  kill "$H2_PID" 2>/dev/null
  return 0
}
trap stop EXIT

start() {
  ( cd "$SRV" && ./start-pentaho.sh >/dev/null ) || fail "start-pentaho.sh failed"
  running=yes
  for (( i = 0; i < TIMEOUT; i += 5 )); do
    if grep -q 'Context \[/pentaho\] startup failed\|One or more listeners failed to start' "$LOGS/catalina.out" 2>/dev/null; then
      tail -80 "$LOGS/catalina.out"; fail "the webapp failed to start"
    fi
    if grep -q 'Server startup in' "$LOGS/catalina.out" 2>/dev/null \
      && grep -qE 'Helix BI Platform started in|The system has finished initializing' "$LOGS/pentaho.log" 2>/dev/null; then
      return 0
    fi
    sleep 5
  done
  tail -80 "$LOGS/catalina.out" 2>/dev/null; tail -80 "$LOGS/pentaho.log" 2>/dev/null
  fail "the server did not finish starting within ${TIMEOUT}s"
}

get() { curl -sS --fail -u admin:password -H 'Accept: application/json' "$BASE/$1"; }
connection() {  # <password> [<connection name> <connector id>]
  local name=${2:-$CONN} cid=${3:-H2KIT}
  printf '{"name":"%s","databaseType":{"name":"H2 (connector e2e)","shortName":"CONNECTOR_%s"},"accessType":"NATIVE",' "$name" "$cid"
  printf '"hostname":"127.0.0.1","databasePort":"%s","databaseName":"kit","username":"kit","password":"%s",' "$H2_PORT" "$1"
  printf '"attributes":{}}'
}

# --- 1. install -----------------------------------------------------------------------------------------------------
step "1. install $ID and start"
out=$("$SRV/helix-plugins.sh" install --yes "$HPK" 2>&1); code=$?
grep -v DEBUG <<< "$out"
[ "$code" = 3 ] || fail "helix-plugins.sh install exited $code, not 3 (staged)"
start
get api/connectors/v1/installed | tee "$WORK/installed.json" | grep -q '"h2kit"' \
  || fail "the server didn't load the connector h2kit: $(cat "$WORK/installed.json")"

# --- 2. Test connection ---------------------------------------------------------------------------------------------
# Test connection for connector connections is CWBA-621 (data-access #68). Until that is in the zip, the answer is
# "driver" and this step is skipped with a warning; once it is, the step is a hard check.
step "2. Test connection"
test_connection() {
  curl -sS -u admin:password -H 'Content-Type: application/json' -X POST \
    "$BASE/plugin/data-access/api/v2/connections/test" -d "$(connection "$1")" | jq -c .
}
ok=$(test_connection "$PASSWORD") || fail "Test connection failed: $ok"
echo "good settings: $ok"
if [ "$(jq -r .reason <<< "$ok")" = driver ]; then
  echo "::warning title=Connector e2e::Test connection doesn't know connector connections yet (CWBA-621, data-access #68): skipped"
else
  [ "$(jq -r .connected <<< "$ok")" = true ] || fail "Test connection with good settings: $ok"
  bad=$(test_connection "wrong-$PASSWORD")
  echo "bad password: $bad"
  [ "$(jq -r .connected <<< "$bad")" = false ] || fail "Test connection with a bad password: $bad"
  grep -qF "$PASSWORD" <<< "$bad" && fail "the bad-password answer shows the password"
fi

# --- 3. a saved connection, through the pooled data source ----------------------------------------------------------
step "3. save the connection $CONN and browse it"
code=$(curl -sS -o "$WORK/put.out" -w '%{http_code}' -u admin:password -H 'Content-Type: application/json' -X PUT \
  "$BASE/plugin/data-access/api/datasource/jdbc/connection/$CONN" -d "$(connection "$PASSWORD")")
[ "$code" = 204 ] || [ "$code" = 200 ] || fail "saving the connection answered $code: $(cat "$WORK/put.out")"
tables=$(get "plugin/data-access/api/v2/connections/$CONN/tables") || fail "listing the connection's tables failed"
echo "$tables" | head -c 600; echo
grep -q 'QUADRANT_ACTUALS' <<< "$tables" || fail "the connection's tables don't include QUADRANT_ACTUALS"

# --- 4. Mondrian ----------------------------------------------------------------------------------------------------
step "4. Mondrian: a cube on $CONN"
code=$(curl -sS -o "$WORK/analysis.out" -w '%{http_code}' -u admin:password -X PUT \
  -F "uploadInput=@$HERE/schema.xml;type=text/xml" -F overwrite=true -F xmlaEnabledFlag=true \
  -F "parameters=Datasource=$CONN" "$BASE/plugin/data-access/api/datasource/analysis/catalog/KitConnector")
[ "${code:0:1}" = 2 ] || fail "publishing the cube answered $code: $(cat "$WORK/analysis.out")"
xmla() {  # <action> <body file>
  curl -sS -u admin:password -H 'Content-Type: text/xml' -H "SOAPAction: \"urn:schemas-microsoft-com:xml-analysis:$1\"" \
    --data-binary "@$2" "$BASE/Xmla"
}
cat > "$WORK/discover.xml" <<'XML'
<SOAP-ENV:Envelope xmlns:SOAP-ENV="http://schemas.xmlsoap.org/soap/envelope/"><SOAP-ENV:Body>
<Discover xmlns="urn:schemas-microsoft-com:xml-analysis"><RequestType>DISCOVER_DATASOURCES</RequestType>
<Restrictions><RestrictionList/></Restrictions><Properties><PropertyList><Content>Data</Content></PropertyList>
</Properties></Discover></SOAP-ENV:Body></SOAP-ENV:Envelope>
XML
sources=$(xmla Discover "$WORK/discover.xml")
DSI=$(sed -n 's#.*<DataSourceInfo>\([^<]*\)</DataSourceInfo>.*#\1#p' <<< "$sources" | head -1)
[ -n "$DSI" ] || DSI=$(sed -n 's#.*<DataSourceName>\([^<]*\)</DataSourceName>.*#\1#p' <<< "$sources" | head -1)
echo "XMLA data source: $DSI"
[ -n "$DSI" ] || { echo "$sources" | head -c 1500; fail "XMLA lists no data source"; }
cat > "$WORK/mdx.xml" <<XML
<SOAP-ENV:Envelope xmlns:SOAP-ENV="http://schemas.xmlsoap.org/soap/envelope/"><SOAP-ENV:Body>
<Execute xmlns="urn:schemas-microsoft-com:xml-analysis"><Command><Statement>
SELECT {[Measures].[Actual]} ON COLUMNS, {[Region].[Region].Members} ON ROWS FROM [Kit Actuals]
</Statement></Command><Properties><PropertyList><DataSourceInfo>$DSI</DataSourceInfo><Catalog>KitConnector</Catalog>
<Format>Tabular</Format><Content>Data</Content></PropertyList></Properties></Execute></SOAP-ENV:Body></SOAP-ENV:Envelope>
XML
mdx=$(xmla Execute "$WORK/mdx.xml")
echo "$mdx" | head -c 1500; echo
grep -q 'Kit North' <<< "$mdx" && grep -qE '>300(\.0+)?(E0)?<' <<< "$mdx" && grep -qE '>50(\.0+)?(E0)?<' <<< "$mdx" \
  || fail "the cube's answer isn't Kit North 300 and Kit South 50"

# --- 5. a report ----------------------------------------------------------------------------------------------------
step "5. a report on $CONN"
R="$WORK/report"
cp -R "$HERE/report" "$R"
( cd "$R" && rm -f ../kit-connector.prpt && zip -q -X -0 ../kit-connector.prpt mimetype \
  && zip -q -X -r ../kit-connector.prpt . -x mimetype ) || fail "could not zip the report"
code=$(curl -sS -o "$WORK/upload.out" -w '%{http_code}' -u admin:password -X PUT -H 'Content-Type: application/octet-stream' \
  --data-binary "@$WORK/kit-connector.prpt" "$BASE/api/repo/files/:public:kit-connector.prpt")
[ "${code:0:1}" = 2 ] || fail "uploading the report answered $code: $(cat "$WORK/upload.out")"
csv=$(curl -sS --fail -u admin:password \
  "$BASE/api/repos/:public:kit-connector.prpt/generatedContent?output-target=table/csv;page-mode=stream") \
  || fail "running the report failed"
echo "$csv" | head -20
for want in 'Kit Analyst' 'Kit Lead' 'Kit Engineer'; do
  grep -q "$want" <<< "$csv" || fail "the report has no $want row"
done

# --- Kettle ---------------------------------------------------------------------------------------------------------
step "Kettle"
echo "::notice title=Connector e2e::Kettle Table input/output on the connector is skipped: it waits for the Kettle bridge (CWBA-624)"

# --- 6. a connector added while the server runs ---------------------------------------------------------------------
# CWBA-633: a new plugin that only brings connectors is applied and loaded when it is installed, with no restart.
step "6. install connector-h2live while the server runs, and use it at once"
LIVE_HPK=$(connector_package connector-h2live h2live "H2 (added live)") || fail "could not build connector-h2live"
JAR="$WORK/cookies"
curl -sS -o /dev/null -c "$JAR" -b "$JAR" -u admin:password "$BASE/api/csrf/token?url=$BASE/api/plugin-manager/v1/install" \
  -D "$WORK/csrf.headers" || fail "could not ask for a CSRF token"
CSRF_HEADER=$(tr -d '\r' < "$WORK/csrf.headers" | sed -n 's/^[Xx]-[Cc][Ss][Rr][Ff]-[Hh][Ee][Aa][Dd][Ee][Rr]: *//p')
CSRF_TOKEN=$(tr -d '\r' < "$WORK/csrf.headers" | sed -n 's/^[Xx]-[Cc][Ss][Rr][Ff]-[Tt][Oo][Kk][Ee][Nn]: *//p')
csrf=()
[ -n "$CSRF_HEADER" ] && [ -n "$CSRF_TOKEN" ] && csrf=(-H "$CSRF_HEADER: $CSRF_TOKEN")
installed=$(curl -sS -c "$JAR" -b "$JAR" -u admin:password "${csrf[@]}" -H 'Accept: application/json' \
  -F "file=@$LIVE_HPK;type=application/octet-stream" "$BASE/api/plugin-manager/v1/install") \
  || fail "installing connector-h2live failed"
echo "$installed" | jq -c . || fail "the install answered: $installed"
[ "$(jq -r .restartNeeded <<< "$installed")" = false ] && [ "$(jq -r .appliedNow <<< "$installed")" = true ] \
  || fail "connector-h2live was not applied at once: $installed"
get api/connectors/v1/installed | grep -q '"h2live"' || fail "h2live isn't among the loaded connectors"
get api/plugin-manager/v1/installed | jq -e '.plugins[] | select(.id == "connector-h2live") | (.status | ascii_downcase) == "running"' \
  >/dev/null || fail "the Plugins page doesn't show connector-h2live as running"
code=$(curl -sS -o "$WORK/put-live.out" -w '%{http_code}' -u admin:password -H 'Content-Type: application/json' -X PUT \
  "$BASE/plugin/data-access/api/datasource/jdbc/connection/LiveConnector" -d "$(connection "$PASSWORD" LiveConnector H2LIVE)")
[ "$code" = 204 ] || [ "$code" = 200 ] || fail "saving LiveConnector answered $code: $(cat "$WORK/put-live.out")"
tables=$(get "plugin/data-access/api/v2/connections/LiveConnector/tables") || fail "listing LiveConnector's tables failed"
grep -q 'QUADRANT_ACTUALS' <<< "$tables" || fail "LiveConnector's tables don't include QUADRANT_ACTUALS: $tables"
echo "LiveConnector browses the test database through h2live, with no restart"

# --- 7. the password in the logs ------------------------------------------------------------------------------------
step "7. the password shows in no server log"
if grep -rlF "$PASSWORD" "$LOGS" 2>/dev/null; then
  fail "the test database's password is in the server logs above"
fi

stop
echo
echo "Connector e2e passed: install, Test connection, a pooled connection, Mondrian, a report, and a connector added"
echo "without a restart, on connector plugins"
