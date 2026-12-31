#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-281: start a fresh Pentaho Server CE with the plugins, and fail on a startup error or a plugin that is not
# registered. By default on the zip's own repository settings, which must be Oak on its file store (backend=oak,
# oak.store=segment, CWBA-181). PENTAHO_SMOKE_BACKEND=jackrabbit2 sets what an administrator staying on Jackrabbit 2
# would: since CWBA-182 the server must refuse to start, say why and how to move to Oak, and touch no repository.
#
#   ci-oak-smoke.sh <pentaho-server-ce zip> <folder of plugins> <work folder> [plugin id ...]
#
# The plugins folder holds plugin zips, unzipped into pentaho-solutions/system, and Helix plugin packages (.hpk,
# CWBA-571), installed the way an administrator does it: with the zip's own helix-plugins.sh while the server is
# stopped, so the Plugin Manager applies them at the start. The CI packages are not signed yet (decision A5), so this
# throwaway server gets allow-unsigned=true when there are any. With PENTAHO_SMOKE_RESTART=1 the server is then
# stopped and started again, and must start as cleanly with the plugins in place, and the manager must have nothing
# waiting and nothing failed.
#
# Startup is watched in the logs only (no requests with credentials while it starts: they can lock the admin
# account). Once both "Server startup in" (Tomcat) and the Pentaho start-up line are logged,
# one request lists the registered plugins. With PENTAHO_SMOKE_CONSOLE=1 the Helix console must load too (CWBA-340).
# PENTAHO_SMOKE_PREINSTALLED="<id> ..." names plugins the zip already has installed (CWBA-692): checked like packages.
# With PENTAHO_SMOKE_KEEP=1 the server stays up after the checks passed, for the tests that follow (CWBA-418).
# Ports: PENTAHO_SMOKE_PORT (8080), PENTAHO_SMOKE_SHUTDOWN_PORT (8005). PENTAHO_SMOKE_PREPARE: a command run with the
# unzipped server folder before the start.
# PENTAHO_SMOKE_REUSE=1 (CWBA-1030): start the server already in <work folder> again, with its repository, instead of
# unzipping a new one; the zip and plugins arguments are then not used. Its logs are cleared first, so the checks see
# this start only.
set -uo pipefail

ZIP=$1
PLUGINS=$2
WORK=$3
shift 3
EXPECTED=( "$@" )
PORT=${PENTAHO_SMOKE_PORT:-8080}
SHUTDOWN_PORT=${PENTAHO_SMOKE_SHUTDOWN_PORT:-8005}
TIMEOUT=${PENTAHO_SMOKE_TIMEOUT:-900}

fail() { echo "::error title=Oak smoke test::$*"; exit 1; }

SRV="$WORK/pentaho-server"
if [ "${PENTAHO_SMOKE_REUSE:-0}" = 1 ]; then
  [ -d "$SRV/pentaho-solutions/system" ] || fail "PENTAHO_SMOKE_REUSE=1 but no server in $WORK"
  rm -f "$SRV"/tomcat/logs/*.log "$SRV"/tomcat/logs/*.txt "$SRV/tomcat/logs/catalina.out"
  PLUGINS=/nonexistent
else
  rm -rf "$WORK" && mkdir -p "$WORK" || fail "cannot create $WORK"
  unzip -q "$ZIP" -d "$WORK" || fail "cannot unzip $ZIP"
fi
[ -d "$SRV/pentaho-solutions/system" ] || fail "no pentaho-server/pentaho-solutions/system in $ZIP"

for p in "$PLUGINS"/*.zip; do
  [ -e "$p" ] || continue
  echo "Plugin: $(basename "$p")"
  unzip -q -o "$p" -d "$SRV/pentaho-solutions/system" || fail "cannot unzip $p"
done

# CWBA-571: packages through the Plugin Manager's command line in the zip (CWBA-564); exit code 3 = staged, applied at
# the next start. Every package must stage: a refused one fails the smoke with the command line's reason.
PACKAGES=()
if compgen -G "$PLUGINS/*.hpk" >/dev/null; then
  [ -x "$SRV/helix-plugins.sh" ] || fail "the zip has no helix-plugins.sh to install the plugin packages with (CWBA-564)"
  printf '# the smoke test only: its plugin packages are not signed yet (decision A5)\nallow-unsigned=true\n' \
    > "$SRV/pentaho-solutions/system/.plugin-manager/plugin-manager.properties" || fail "cannot write plugin-manager.properties"
  for p in "$PLUGINS"/*.hpk; do
    echo "Plugin package: $(basename "$p")"
    out=$("$SRV/helix-plugins.sh" install --yes "$(cd "$(dirname "$p")" && pwd)/$(basename "$p")" 2>&1); code=$?
    grep -v 'DEBUG' <<< "$out"
    [ "$code" = 3 ] || fail "helix-plugins.sh install $(basename "$p") exited $code, not 3 (staged): see above"
    PACKAGES+=( "$(basename "$p")" )
  done
  "$SRV/helix-plugins.sh" plan 2>/dev/null
fi

# CWBA-974: PENTAHO_SMOKE_PREPARE names a command run with the server folder before the start, e.g. the e2e's
# helix-console/e2e-sso/prepare-server.sh, which points the SSO plugin at the test Keycloak.
if [ -n "${PENTAHO_SMOKE_PREPARE:-}" ]; then
  $PENTAHO_SMOKE_PREPARE "$SRV" || fail "PENTAHO_SMOKE_PREPARE ($PENTAHO_SMOKE_PREPARE) failed"
fi

PROPS="$SRV/pentaho-solutions/system/repository.spring.properties"
BACKEND=${PENTAHO_SMOKE_BACKEND:-oak}
if [ "$BACKEND" = oak ]; then
  # the zip's own settings, as a fresh install gets them (CWBA-181): Oak on its file store
  grep -q '^backend=oak$' "$PROPS" && grep -q '^oak.store=segment$' "$PROPS" \
    || fail "the zip does not ship backend=oak and oak.store=segment in repository.spring.properties"
else
  # what an administrator sets to stay on (or go back to) Jackrabbit 2: refused since CWBA-182
  sed -i.bak -e "s/^backend=.*/backend=$BACKEND/" "$PROPS"
  grep -q "^backend=$BACKEND$" "$PROPS" || fail "could not set backend=$BACKEND in $PROPS"
fi
echo "Backend: $(grep -E '^(backend|oak.store)=' "$PROPS" | tr '\n' ' ')"

sed -i.bak -e "s/port=\"8080\"/port=\"$PORT\"/" -e "s/port=\"8005\"/port=\"$SHUTDOWN_PORT\"/" \
  "$SRV/tomcat/conf/server.xml"

# On a machine already running a Pentaho server, the bundled HSQLDB must move too. Its port is one setting,
# web.xml's hsqldb-port (CWBA-341): the datasources in context.xml and the sample connections follow it.
HSQLDB_PORT=${PENTAHO_SMOKE_HSQLDB_PORT:-9001}
if [ "$HSQLDB_PORT" != 9001 ]; then
  WEBXML="$SRV/tomcat/webapps/pentaho/WEB-INF/web.xml"
  sed -i.bak -e "/<param-name>hsqldb-port<\/param-name>/{n;s#<param-value>[0-9]*</param-value>#<param-value>$HSQLDB_PORT</param-value>#;}" "$WEBXML"
  grep -A1 '<param-name>hsqldb-port</param-name>' "$WEBXML" | grep -q "<param-value>$HSQLDB_PORT</param-value>" \
    || fail "could not set hsqldb-port in $WEBXML (a zip from before CWBA-341?)"
fi

LOGS="$SRV/tomcat/logs"
export JAVA_XMS=1024m JAVA_XMX=${JAVA_XMX:-4096m}

stop() { ( cd "$SRV" && ./stop-pentaho.sh >/dev/null 2>&1 ); }

# Starts the server and waits, in the logs only, until it started or failed: sets ready=yes when it started.
start_and_wait() {
  ( cd "$SRV" && ./start-pentaho.sh ) || fail "start-pentaho.sh failed"
  ready=""
  for (( i = 0; i < TIMEOUT; i += 5 )); do
    if grep -q 'Context \[/pentaho\] startup failed\|One or more listeners failed to start' "$LOGS/catalina.out" 2>/dev/null; then
      break
    fi
    # the server logs through log4j2 (pentaho.log); with another SLF4J provider it never writes the line waited on
    if grep -q 'SLF4J(I): Actual provider is of type \[' "$LOGS/catalina.out" 2>/dev/null \
      && ! grep -q 'SLF4J(I): Actual provider is of type \[org.apache.logging.slf4j' "$LOGS/catalina.out"; then
      grep -n 'SLF4J' "$LOGS/catalina.out" | head -10
      fail "SLF4J chose a provider other than log4j2 (above), so the server does not log to pentaho.log: a second SLF4J binding is in WEB-INF/lib or a plugin's lib"
    fi
    # New builds log "Helix BI Platform started in …"; a server published before that change still logs "The system has
    # finished initializing". Accept either, so this works against both. Drop the old one once a build with the new line
    # is the published helix-rebrand server.
    if grep -q 'Server startup in' "$LOGS/catalina.out" 2>/dev/null \
      && grep -qE 'Helix BI Platform started in|The system has finished initializing' "$LOGS/pentaho.log" 2>/dev/null; then
      ready=yes
      break
    fi
    sleep 5
  done
}

start_and_wait
trap stop EXIT

if [ "$BACKEND" = jackrabbit2 ]; then
  # CWBA-182: Jackrabbit 2 is retired. The webapp must stop with the message that says how to move to Oak, having
  # created no repository: no Jackrabbit 2 workspace, no Oak store.
  [ -z "$ready" ] || fail "the server started on backend=jackrabbit2: Jackrabbit 2 is retired (CWBA-182) and must be refused"
  grep -q 'Context \[/pentaho\] startup failed\|One or more listeners failed to start' "$LOGS/catalina.out" 2>/dev/null \
    || { tail -80 "$LOGS/catalina.out" 2>/dev/null; fail "backend=jackrabbit2: the webapp neither started nor failed within ${TIMEOUT}s"; }
  said=$(cat "$LOGS/catalina.out" "$LOGS/pentaho.log" 2>/dev/null)
  for text in 'Repository backend "jackrabbit2"' 'is not available in this release; available: oak' \
              'Jackrabbit 2 was retired (CWBA-182)' 'migrate-repository.sh'; do
    grep -qF "$text" <<< "$said" || { tail -80 "$LOGS/catalina.out" 2>/dev/null; fail "backend=jackrabbit2 was refused, but the logs don't say: $text"; }
  done
  [ ! -d "$SRV/pentaho-solutions/system/jackrabbit/repository/workspaces" ] || fail "backend=jackrabbit2 created Jackrabbit 2 workspaces"
  [ ! -d "$SRV/pentaho-solutions/system/jackrabbit/oak" ] || fail "backend=jackrabbit2 created an Oak store"
  echo "Smoke test passed: backend=jackrabbit2 is refused at startup with the move-to-Oak message, and no repository was created"
  exit 0
fi

check_started() {
  local errors=0 sev err end
  # Tomcat's SEVERE lines and Pentaho's ERROR/FATAL lines written while starting
  sev=$(grep -n 'SEVERE' "$LOGS/catalina.out" 2>/dev/null | head -40)
  if [ -n "$sev" ]; then
    echo "== SEVERE in catalina.out"; echo "$sev"; errors=1
  fi
  if [ -f "$LOGS/pentaho.log" ]; then
    end=$(grep -nE 'Helix BI Platform started in|The system has finished initializing' "$LOGS/pentaho.log" | head -1 | cut -d: -f1)
    err=$(head -n "${end:-999999}" "$LOGS/pentaho.log" | grep -nE '^[0-9-]+ [0-9:,]+ (ERROR|FATAL) ' | head -40)
    if [ -n "$err" ]; then
      echo "== ERROR/FATAL in pentaho.log while starting"; echo "$err"; errors=1
    fi
  fi
  if [ -z "$ready" ]; then
    echo "== catalina.out (last 80 lines)"; tail -80 "$LOGS/catalina.out" 2>/dev/null
    echo "== pentaho.log (last 80 lines)"; tail -80 "$LOGS/pentaho.log" 2>/dev/null
    fail "the server did not finish starting within ${TIMEOUT}s"
  fi
  [ "$errors" = 0 ] || fail "errors while starting (above)"
}
check_started

if [ "$BACKEND" = oak ]; then
  # on Oak's file store, not Jackrabbit 2
  ls "$SRV/pentaho-solutions/system/jackrabbit/oak"/*.tar >/dev/null 2>&1 \
    || fail "no Oak file store in pentaho-solutions/system/jackrabbit/oak: is backend=oak in effect?"
  [ ! -d "$SRV/pentaho-solutions/system/jackrabbit/repository/workspaces" ] \
    || fail "Jackrabbit 2 created workspaces: the server did not run on Oak"
fi

# one request, after startup: the registered plugins. The fresh server's own default administrator; the
# password goes in the Authorization header, never in the URL.
check_registered() {
  local ids missing=()
  ids=$(curl -sS --fail -u admin:password -H 'Accept: application/json' \
    "http://localhost:$PORT/pentaho/api/plugin-manager/ids") || fail "the plugin list request failed"
  echo "Registered plugins: $ids"
  for id in "${EXPECTED[@]}"; do
    grep -q "\"$id\"" <<< "$ids" || missing+=( "$id" )
  done
  [ ${#missing[@]} = 0 ] || fail "plugins not registered: ${missing[*]}"
}
check_registered
# CWBA-624b-2: the zip has the Kettle side of connector plugins (helix-connectors-kettle) in system/pipelines/plugins,
# without its own helix-plugin-core, and Kettle loaded it at start with the server's connectors. Required with
# PENTAHO_SMOKE_KETTLE_CONNECTORS=1 (the server-ce build); older zips that other workflows start are only reported.
check_kettle_connectors() {
  local dir="$SRV/pentaho-solutions/system/pipelines/plugins/helix-connectors-kettle" line
  if ! ls "$dir"/helix-connectors-kettle-*.jar >/dev/null 2>&1; then
    [ "${PENTAHO_SMOKE_KETTLE_CONNECTORS:-0}" = 1 ] || { echo "Kettle connector types: not in this zip"; return 0; }
    fail "no helix-connectors-kettle jar in pentaho-solutions/system/pipelines/plugins/helix-connectors-kettle"
  fi
  ! ls "$dir"/lib/helix-plugin-core-*.jar >/dev/null 2>&1 \
    || fail "helix-connectors-kettle brings its own helix-plugin-core: the server's must be the only one"
  line=$(grep -o 'Helix connectors for Kettle: .*' "$LOGS/pentaho.log" 2>/dev/null | head -1)
  [ -n "$line" ] || fail "Kettle did not load helix-connectors-kettle: no 'Helix connectors for Kettle' line in pentaho.log"
  grep -q "from the host's connectors" <<< "$line" \
    || fail "helix-connectors-kettle did not get the server's connectors: $line"
  echo "Kettle connector types: $line"
}
check_kettle_connectors
# CWBA-340/58: the Helix console ships in the zip at /pentaho/console/, and the GWT console doesn't
console=""
if [ "${PENTAHO_SMOKE_CONSOLE:-0}" = 1 ]; then
  BASE="http://localhost:$PORT/pentaho"
  [ -f "$SRV/tomcat/webapps/pentaho/console/index.html" ] || fail "no console/index.html in the webapp: did the helix-console module build?"
  # CWBA-58: the GWT console is gone: no /mantle in the webapp, and no GWT SDK jars in WEB-INF/lib
  # (gwt-servlet stays: the GWT-RPC endpoints plugins use).
  [ ! -e "$SRV/tomcat/webapps/pentaho/mantle" ] || fail "the webapp still has /mantle: the GWT console is back in the zip"
  gwtjars=$(ls "$SRV/tomcat/webapps/pentaho/WEB-INF/lib" | grep -iE '^(gwt-user|gwt-dev|gwtx|gwt-fx|gwt-incubator|commons-gwt-widgets|commons-xul-gwt)' || true)
  [ -z "$gwtjars" ] || fail "GWT SDK jars in the webapp: $gwtjars"
  page=$(curl -sS --fail -u admin:password "$BASE/console/") || fail "GET /pentaho/console/ failed"
  grep -q '<div id="root">' <<< "$page" || fail "/pentaho/console/ is not the console's index.html"
  # a deep link gets the same page (Console Page Filter)
  deep=$(curl -sS --fail -u admin:password "$BASE/console/files") || fail "GET /pentaho/console/files failed"
  [ "$deep" = "$page" ] || fail "the deep link /pentaho/console/files did not get the console's index.html"
  script=$(grep -o 'src="/pentaho/console/assets/[^"]*\.js"' <<< "$page" | head -1 | sed 's/^src="\/pentaho//; s/"$//')
  [ -n "$script" ] || fail "no main script in the console's index.html"
  ctype=$(curl -sS --fail -u admin:password -o /dev/null -w '%{content_type}' "$BASE$script") || fail "GET /pentaho$script failed"
  grep -q javascript <<< "$ctype" || fail "/pentaho$script is served as '$ctype', not JavaScript"
  # the classic console is retired (CWBA-57): /Home redirects to the Helix console
  home=$(curl -sS -u admin:password -o /dev/null -w '%{http_code} %{redirect_url}' "$BASE/Home") || fail "GET /pentaho/Home failed"
  [[ "$home" == "302 "*"/pentaho/console/home" ]] || fail "/pentaho/Home should redirect to /pentaho/console/home, got: $home"
  console="; Helix console loads at /pentaho/console/ ($script)"

  # CWBA-725: frame-ancestors 'self' and X-Frame-Options SAMEORIGIN on every response: the login page (anonymous) and
  # a console page; a page with its own frame policy (the Studio Dashboards view) sends only that one. Only for a zip
  # that has the filter: the console e2e runs this script against the last published zip, which may predate it.
  if grep -q FrameAncestorsFilter "$SRV/tomcat/webapps/pentaho/WEB-INF/web.xml"; then
    frame_headers() { curl -sS -o /dev/null -D - "$@" | tr -d '\r' | grep -iE '^(content-security-policy|x-frame-options):' | sort; }
    want=$'Content-Security-Policy: frame-ancestors \'self\'\nX-Frame-Options: SAMEORIGIN'
    got=$(frame_headers "$BASE/Login")
    [ "$got" = "$want" ] || fail "the login page's frame headers are wrong: ${got:-none}"
    got=$(frame_headers -u admin:password "$BASE/console/home")
    [ "$got" = "$want" ] || fail "the console's frame headers are wrong: ${got:-none}"
    if [[ " ${EXPECTED[*]} " == *" studio-dashboards "* ]]; then
      curl -sS --fail -u admin:password -X PUT -H 'Content-Type: application/octet-stream' \
        --data-binary '{"version":1,"kind":"dashboard","title":"Frame check","widgets":[],"parameters":[]}' \
        "$BASE/api/repo/files/:public:smoke-frame-check.xboard" >/dev/null || fail "couldn't save the frame-check dashboard"
      got=$(frame_headers -u admin:password "$BASE/api/repos/:public:smoke-frame-check.xboard/xboard.view")
      [ "$(grep -ci '^content-security-policy:.*frame-ancestors' <<< "$got")" = 1 ] && ! grep -qi '^x-frame-options' <<< "$got" \
        || fail "the dashboard view should send only its own frame policy, got: ${got:-none}"
    fi
    console="$console; frame headers checked"
  fi
fi

# CWBA-746: a write signed in by the browser session (form sign-in, cookie, no Authorization header) needs the session's
# CSRF token: without it 403 with X-CSRF-REJECTED, with the token from /api/csrf/token it goes through. Only for a zip
# that has the check: the console e2e runs this script against the last published zip, which may predate it.
csrf=""
if grep -q csrfProtectionFilter "$SRV/pentaho-solutions/system/applicationContext-spring-security.xml" 2>/dev/null; then
  B="http://localhost:$PORT/pentaho"
  JAR=$(mktemp)
  signin=$(curl -sS -o /dev/null -w '%{http_code} %{redirect_url}' -c "$JAR" -b "$JAR" \
    --data-urlencode j_username=admin --data-urlencode j_password=password "$B/j_spring_security_check") \
    || fail "the form sign-in failed"
  [[ "$signin" == 302* && "$signin" != *login_error* ]] || fail "the form sign-in did not sign in: $signin"
  # a name of its own per start: a server started again (PENTAHO_SMOKE_REUSE) already has the first start's folder
  target="$B/api/repo/dirs/:home:admin:smoke-csrf-check-$(date +%s)"
  got=$(curl -sS -o /dev/null -D - -c "$JAR" -b "$JAR" -X PUT "$target" | tr -d '\r')
  { grep -qE '^HTTP/[0-9.]+ 403' <<< "$got" && grep -qi '^x-csrf-rejected: true' <<< "$got"; } \
    || fail "a session write without the CSRF token should get 403 with X-CSRF-REJECTED, got: $(head -1 <<< "$got")"
  hdrs=$(curl -sS -o /dev/null -D - -c "$JAR" -b "$JAR" "$B/api/csrf/token?url=$target" | tr -d '\r')
  name=$(grep -i '^x-csrf-header:' <<< "$hdrs" | head -1 | cut -d' ' -f2)
  token=$(grep -i '^x-csrf-token:' <<< "$hdrs" | head -1 | cut -d' ' -f2)
  [ -n "$name" ] && [ -n "$token" ] || fail "/api/csrf/token handed out no token for the session"
  code=$(curl -sS -o /dev/null -w '%{http_code}' -c "$JAR" -b "$JAR" -X PUT -H "$name: $token" "$target")
  [ "$code" = 200 ] || fail "a session write with the CSRF token got $code, not 200"
  rm -f "$JAR"
  csrf="; session writes need the CSRF token"
fi

# CWBA-949: Tomcat's own error pages name no server or version: an anonymous 401, a 404 outside the web application,
# and a 400 for a path Tomcat refuses before it reaches the web application; no Server header either. Only for a zip
# whose server.xml has the valve: other workflows run this script against the last published zip, which may predate it.
errors=""
if grep -q 'org.apache.catalina.valves.ErrorReportValve' "$SRV/tomcat/conf/server.xml" 2>/dev/null; then
  for u in /pentaho/api/version/show /smoke-cwba949-missing '/pentaho/api/repo/files/..%2F..%2Fsmoke/content'; do
    got=$(curl -sS --path-as-is -D - "http://localhost:$PORT$u" | tr -d '\r') || fail "GET $u failed"
    code=$(head -1 <<< "$got" | cut -d' ' -f2)
    [[ "$code" == 4* ]] || fail "GET $u should be refused, got $code"
    ! grep -qi 'apache tomcat' <<< "$got" || fail "the $code page for $u names the server: $(grep -oi 'apache tomcat[^<]*' <<< "$got" | head -1)"
    ! grep -qi '^server:' <<< "$got" || fail "the $code answer for $u sends a Server header"
  done
  errors="; error pages name no server"
fi

# CWBA-950: hardening headers from the web application's Security Headers Filter: the sign-in page and a signed-in API
# answer get nosniff, Referrer-Policy and no-store; a console script gets nosniff and keeps its own caching; no HSTS over
# plain HTTP. Only for a zip whose web.xml has the filter (other workflows run this against the last published zip).
headers=""
if grep -q SecurityHeadersFilter "$SRV/tomcat/webapps/pentaho/WEB-INF/web.xml" 2>/dev/null; then
  B950="http://localhost:$PORT/pentaho"
  check_headers() { # <what> <headers> <want no-store: 1|0>
    grep -qi '^x-content-type-options: nosniff' <<< "$2" || fail "$1: no X-Content-Type-Options: nosniff"
    grep -qi '^referrer-policy: same-origin' <<< "$2" || fail "$1: no Referrer-Policy: same-origin"
    ! grep -qi '^strict-transport-security:' <<< "$2" || fail "$1: HSTS sent over plain HTTP"
    if [ "$3" = 1 ]; then
      grep -qi '^cache-control: no-store' <<< "$2" || fail "$1: no Cache-Control: no-store"
    else
      ! grep -qi '^cache-control:.*no-store' <<< "$2" || fail "$1: no-store on a file the browser should keep"
    fi
  }
  got=$(curl -sS -o /dev/null -D - "$B950/Login" | tr -d '\r') || fail "GET /pentaho/Login failed"
  check_headers "GET /pentaho/Login" "$got" 1
  got=$(curl -sS --fail -o /dev/null -D - -u admin:password -H 'Accept: application/json' "$B950/api/userrolelist/roles" | tr -d '\r') \
    || fail "GET /pentaho/api/userrolelist/roles failed"
  check_headers "GET /pentaho/api/userrolelist/roles" "$got" 1
  if [ -f "$SRV/tomcat/webapps/pentaho/console/index.html" ]; then
    js=$(grep -o 'src="/pentaho/console/assets/[^"]*\.js"' "$SRV/tomcat/webapps/pentaho/console/index.html" | head -1 | sed 's/^src="\/pentaho//; s/"$//')
    [ -n "$js" ] || fail "no main script in the console's index.html"
    got=$(curl -sS --fail -o /dev/null -D - -u admin:password "$B950$js" | tr -d '\r') || fail "GET /pentaho$js failed"
    check_headers "GET /pentaho$js" "$got" 0
    grep -qi '^content-type:.*javascript' <<< "$got" || fail "/pentaho$js is not served as JavaScript (nosniff would block it)"
  fi
  headers="; hardening headers"
fi

# CWBA-951: a new user or role whose name isn't plain text is refused with 400 and the allowed characters, also when
# the markup is URL-encoded; nothing is created. Only for a zip that has the rule (AccountNames in the platform api jar).
names=""
if unzip -l "$(ls "$SRV"/tomcat/webapps/pentaho/WEB-INF/lib/pentaho-platform-api-*.jar 2>/dev/null | head -1)" 2>/dev/null \
    | grep -q 'com/crosswalkdata/platform/security/AccountNames.class'; then
  B951="http://localhost:$PORT/pentaho/api/userroledao"
  for bad in '<b>smoke951</b>' '%3Cb%3Esmoke951'; do
    got=$(curl -sS -o /dev/null -D - -u admin:password -X PUT -H 'Content-Type: application/json' \
      -d "{\"userName\":\"$bad\",\"password\":\"Smoke951!pass\"}" "$B951/createUser" | tr -d '\r') || fail "PUT createUser failed"
    [ "$(head -1 <<< "$got" | cut -d' ' -f2)" = 400 ] || fail "createUser '$bad' was not refused: $(head -1 <<< "$got")"
    grep -qi '^PUC_VALIDATION_ERROR_MESSAGE: A user name may use only' <<< "$got" || fail "createUser '$bad': no allowed-characters message"
  done
  code=$(curl -sS -o /dev/null -w '%{http_code}' -u admin:password -X PUT "$B951/createRole?roleName=R%26D%3Csmoke951%3E") \
    || fail "PUT createRole failed"
  [ "$code" = 400 ] || fail "createRole with markup was not refused: $code"
  ! curl -sS --fail -u admin:password -H 'Accept: application/json' "$B951/users" | grep -q smoke951 \
    || fail "a refused user was created"
  ! curl -sS --fail -u admin:password -H 'Accept: application/json' "$B951/roles" | grep -q smoke951 \
    || fail "a refused role was created"
  names="; markup names refused"
fi

# CWBA-952: the full user and role lists are for those who manage security; anyone signed in searches names, a few at
# a time. A user made for the check, then deleted. Only for a zip that has the rule (PrincipalLists in the repository
# jar): other workflows run this script against the last published zip, which may predate it.
lists=""
if unzip -l "$(ls "$SRV"/tomcat/webapps/pentaho/WEB-INF/lib/pentaho-platform-repository-[0-9]*.jar 2>/dev/null | head -1)" 2>/dev/null \
    | grep -q 'com/crosswalkdata/platform/security/PrincipalLists.class'; then
  B952="http://localhost:$PORT/pentaho/api"
  U952="smoke952user"; P952='Smoke952!pass'
  code=$(curl -sS -o /dev/null -w '%{http_code}' -u admin:password -X PUT -H 'Content-Type: application/json' \
    -d "{\"userName\":\"$U952\",\"password\":\"$P952\"}" "$B952/userroledao/createUser") || fail "PUT createUser failed"
  case "$code" in 200|204) ;; *) fail "making the CWBA-952 check user got $code" ;; esac
  for path in userrolelist/users userrolelist/roles userrolelist/allRoles userrolelist/permission-users \
      userrolelist/permission-roles userroledao/users userroledao/roles; do
    code=$(curl -sS -o /dev/null -w '%{http_code}' -u "$U952:$P952" -H 'Accept: application/json' "$B952/$path")
    [ "$code" = 403 ] || fail "$path for a user who doesn't manage security got $code, not 403"
  done
  [ "$(curl -sS -o /dev/null -w '%{http_code}' -u admin:password -H 'Accept: application/json' "$B952/userrolelist/users")" = 200 ] \
    || fail "userrolelist/users for admin is not 200"
  found=$(curl -sS --fail -u "$U952:$P952" -H 'Accept: application/json' "$B952/userrolelist/search?type=user&q=ad") \
    || fail "search as a user who doesn't manage security failed"
  python3 -c 'import json,sys
u=json.loads(sys.argv[1]).get("users") or []
u=u if isinstance(u,list) else [u]
assert "admin" in u and len(u)<=20 and all(n.lower().startswith("ad") for n in u), u' "$found" \
    || fail "search for \"ad\" answered $found"
  short=$(curl -sS --fail -u "$U952:$P952" -H 'Accept: application/json' "$B952/userrolelist/search?type=user&q=a")
  ! grep -q admin <<< "$short" || fail "a one-letter search answered names: $short"
  curl -sS -o /dev/null -u admin:password -X PUT "$B952/userroledao/deleteUsers?userNames=$U952" || true
  lists="; full user lists for administrators only"
fi

# CWBA-958: a folder shared with its own permissions can be put back to inheriting through the ACL API: GET the ACL,
# switch entriesInheriting, PUT it back with its entries still in it (permissions as arrays: CWBA-1267). Only for a zip
# that has the fix (RepositoryFileAclAdapter.unmarshal sets inheriting after the entries): other workflows run this
# script against the last published zip, which may predate it.
inherit=""
REPO958=$(ls "$SRV"/tomcat/webapps/pentaho/WEB-INF/lib/pentaho-platform-repository-[0-9]*.jar 2>/dev/null | head -1)
JAVAP958="${JAVA_HOME:+$JAVA_HOME/bin/}javap"
if [ -n "$REPO958" ] && "$JAVAP958" -c -classpath "$REPO958" \
    org.pentaho.platform.repository2.unified.webservices.RepositoryFileAclAdapter 2>/dev/null \
    | awk '/RepositoryFileAcl unmarshal\(/{m=1} m&&/Builder\.(ace|entriesInheriting):/{last=$0} m&&/^$/{m=0} END{exit last ~ /entriesInheriting/ ? 0 : 1}'; then
B958="http://localhost:$PORT/pentaho/api/repo"
F958=":public:smoke-958-$(date +%s)"
acl958() { curl -sS --fail -u admin:password -H 'Accept: application/json' "$B958/files/$F958/acl"; }
put958() { # $1: true or false; off also gives the folder an entry of its own, as sharing does
  acl958 | python3 -c 'import json,sys
a=json.load(sys.stdin); on=sys.argv[1]=="true"; a["entriesInheriting"]=on
if not on: a["aces"]=[{"recipient":"Authenticated","recipientType":1,"permissions":[0],"modifiable":True}]
for e in a.get("aces") or []:
  p=e.get("permissions"); e["permissions"]=[int(x) for x in (p if isinstance(p,list) else [p])]
print(json.dumps(a))' "$1" | curl -sS -o /dev/null -w '%{http_code}' -u admin:password -X PUT \
    -H 'Content-Type: application/json' --data-binary @- "$B958/files/$F958/acl"; }
inheriting958() { acl958 | python3 -c 'import json,sys; print(str(json.load(sys.stdin)["entriesInheriting"]).lower())'; }
code=$(curl -sS -o /dev/null -w '%{http_code}' -u admin:password -X PUT "$B958/dirs/$F958") || fail "PUT dirs failed"
[ "$code" = 200 ] || fail "making $F958 got $code"
[ "$(inheriting958)" = true ] || fail "a new folder does not inherit"
[ "$(put958 false)" = 200 ] && [ "$(inheriting958)" = false ] || fail "sharing $F958 did not turn inheriting off"
# CWBA-1267: the GET answer, whose single permission is a plain value, can be sent back as it is (for a zip whose
# platform api jar reads a single value as an array)
API1267=$(ls "$SRV"/tomcat/webapps/pentaho/WEB-INF/lib/pentaho-platform-api-[0-9]*.jar 2>/dev/null | head -1)
if [ -n "$API1267" ] && "$JAVAP958" -v -classpath "$API1267" \
    org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclAceDto 2>/dev/null \
    | grep -q ACCEPT_SINGLE_VALUE_AS_ARRAY; then
  code=$(acl958 | curl -sS -o /dev/null -w '%{http_code}' -u admin:password -X PUT -H 'Content-Type: application/json' \
    --data-binary @- "$B958/files/$F958/acl")
  [ "$code" = 200 ] || fail "the ACL of $F958 sent back as GET gave it got $code, not 200"
  [ "$(inheriting958)" = false ] || fail "sending $F958's ACL back as it was changed its inheriting"
  inherit="; an ACL can be sent back as read"
fi
code=$(put958 true); [ "$code" = 200 ] || fail "switching $F958 back to inheriting got $code, not 200"
[ "$(inheriting958)" = true ] || fail "$F958 was saved with inheriting on but reads back as not inheriting"
id958=$(acl958 | python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])')
curl -sS -o /dev/null -u admin:password -X PUT -H 'Content-Type: text/plain' --data "$id958" "$B958/files/deletepermanent" \
  || true
inherit="$inherit; folder inheriting can be switched back on"
fi

# CWBA-571: the packages were applied at the start: nothing waiting and nothing failed (exit code 2), each one listed.
# CWBA-692: PENTAHO_SMOKE_PREINSTALLED names plugins the zip came with (a bundled zip); they are checked the same way.
managed=""
MANAGED_IDS=()
for p in ${PACKAGES[@]+"${PACKAGES[@]}"}; do MANAGED_IDS+=( "${p%-[0-9]*.hpk}" ); done
for id in ${PENTAHO_SMOKE_PREINSTALLED:-}; do MANAGED_IDS+=( "$id" ); done
if [ ${#MANAGED_IDS[@]} -gt 0 ]; then
  out=$("$SRV/helix-plugins.sh" status 2>/dev/null); code=$?
  [ "$code" = 2 ] || { echo "$out"; fail "after the start the Plugin Manager still has changes waiting or failed (status exit $code, above)"; }
  listed=$("$SRV/helix-plugins.sh" list 2>/dev/null) || fail "helix-plugins.sh list failed"
  echo "$listed"
  for id in "${MANAGED_IDS[@]}"; do
    # "<id>  <version>  <name>" for a plugin the manager installed ("-" and "not installed by ..." otherwise)
    grep -qE "^$id +[0-9]" <<< "$listed" || fail "helix-plugins.sh list does not show $id as installed by the Plugin Manager"
  done
  managed="; installed through the Plugin Manager: ${MANAGED_IDS[*]}"
fi

# CWBA-1125: samples packages (samples-*.hpk) are imported at the start, after the default content. Wait for each
# one's line from the importer, so that tests that follow find its samples; a failure fails the smoke test.
samples=""
SAMPLE_IDS=()
for p in ${PACKAGES[@]+"${PACKAGES[@]}"}; do
  id=$(basename "${p%-[0-9]*.hpk}")
  case "$id" in samples-*) SAMPLE_IDS+=( "$id" ) ;; esac
done
for id in ${SAMPLE_IDS[@]+"${SAMPLE_IDS[@]}"}; do
  for (( i = 0; i < 300; i += 2 )); do
    line=$(grep -h -E "Samples package $id [^ ]+: (imported=|stopped|will be tried again)" "$LOGS"/pentaho.log* 2>/dev/null | tail -1 || true)
    [ -z "$line" ] || break
    sleep 2
  done
  [ -n "$line" ] || fail "the samples package $id wasn't imported within 300s (no line from the importer in pentaho.log)"
  case "$line" in
    *"imported="*) echo "Samples: ${line#*Samples package }" ;;
    *) fail "the samples package $id failed: ${line#*Samples package }" ;;
  esac
done
[ ${#SAMPLE_IDS[@]} -eq 0 ] || samples="; samples packages imported: ${SAMPLE_IDS[*]}"

# CWBA-571: a second start with the plugins in place must be as clean as the first.
restarted=""
if [ "${PENTAHO_SMOKE_RESTART:-0}" = 1 ]; then
  stop
  for (( i = 0; i < 120; i += 2 )); do
    (exec 3<>"/dev/tcp/localhost/$PORT") 2>/dev/null || break
    sleep 2
  done
  if (exec 3<>"/dev/tcp/localhost/$PORT") 2>/dev/null; then
    # what keeps it up: a thread dump of this server's Tomcat, into the uploaded logs
    pid=$(pgrep -f -- "-Dcatalina.base=$SRV/tomcat" | head -1)
    [ -z "$pid" ] || jcmd "$pid" Thread.print > "$LOGS/stop-thread-dump.txt" 2>&1 || true
    fail "the server still answers on port $PORT 120s after stop-pentaho.sh (thread dump: stop-thread-dump.txt in the logs)"
  fi
  for f in catalina.out pentaho.log; do
    [ -f "$LOGS/$f" ] && mv "$LOGS/$f" "$LOGS/$f.first-start"
  done
  echo "Restarting"
  start_and_wait
  check_started
  check_registered
  if [ ${#PACKAGES[@]} -gt 0 ]; then
    "$SRV/helix-plugins.sh" status >/dev/null 2>&1; code=$?
    [ "$code" = 2 ] || fail "after the restart the Plugin Manager has changes waiting or failed (status exit $code)"
  fi
  restarted="; restarted cleanly"
fi

echo "Smoke test passed: started on backend=$BACKEND with no startup errors; plugins registered: ${EXPECTED[*]}$console$csrf$errors$headers$names$lists$inherit$managed$samples$restarted"
if [ "${PENTAHO_SMOKE_KEEP:-0}" = 1 ]; then
  # The sample content is imported in the background, for about a minute after the start. The importer renames each
  # zip when it is done with it, also after an error.
  CONTENT="$SRV/pentaho-solutions/system/default-content"
  for (( i = 0; i < 300; i += 2 )); do
    compgen -G "$CONTENT/*.zip" >/dev/null || break
    sleep 2
  done
  ! compgen -G "$CONTENT/*.zip" >/dev/null || fail "the sample content was not imported within 300s: $(ls "$CONTENT")"
  echo "Sample content: $(ls "$CONTENT" | tr '\n' ' ') (${i}s after the checks)"
  # CWBA-1088: a renamed zip only says the importer finished with it; one of its files must really be in the repository.
  # Only at the start that imported it: a server started again (PENTAHO_SMOKE_REUSE) imported its zips earlier, and their
  # content may have changed since, e.g. a samples package removed what an engine taken out no longer serves (CWBA-1120)
  for done_zip in "$CONTENT"/*.zip?*; do
    [ "${PENTAHO_SMOKE_REUSE:-0}" != 1 ] || break
    [ -f "$done_zip" ] || continue
    # a file the importer keeps in the repository tree, under public/. Models at the zip's root (.xmi, .mondrian.xml)
    # go to the metadata and analysis services instead, so they are never found there (CWBA-1093).
    entry=$(unzip -Z1 "$done_zip" 2>/dev/null | grep '^public/' | grep -v '/$' \
      | grep -v -e '\.locale$' -e '\.properties$' -e '\.xmi$' -e '\.mondrian\.xml$' | head -1)
    [ -n "$entry" ] || fail "the sample content zip $(basename "$done_zip") has no file under public/ to check it was imported by"
    id=":$(sed 's#/#:#g' <<< "$entry")"
    code=$(curl -s -o /dev/null -w '%{http_code}' -u admin:password \
      "http://localhost:$PORT/pentaho/api/repo/files/$(python3 -c 'import sys,urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=":"))' "$id")/properties")
    [ "$code" = 200 ] || fail "the sample content in $(basename "$done_zip") was not imported: /$entry is not in the repository ($code)"
    echo "Sample content imported: /$entry"
  done
  trap - EXIT
  echo "The server keeps running on port $PORT"
fi
