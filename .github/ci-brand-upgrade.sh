#!/bin/bash
# SPDX-FileCopyrightText: 2027 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-1504: upgrades and backups keep the brand (white label, epic CWBA-1477), end to end on this build's server.
#
#   1. a new server serves the Helix default brand (revision 0), signed out
#   2. an administrator imports docs/brand/samples/lakeside-health as brand-pack.zip and publishes it (revision 1);
#      the public brand, brand.css and the logo files are served, signed out
#   3. the upgrade in place: the server is stopped and the same build unzipped over it, as an administrator updating a
#      server does; it starts with the brand as before (same revision, hash, name, brand.css, files, revisions)
#   4. the backup: pentaho-solutions/system/helix-brand is copied to a folder outside the server, and a new server
#      (fresh unzip, nothing kept) started with HELIX_BRAND_DIR naming that copy serves the same brand; so does the
#      container case, a volume named by HELIX_BRAND_DIR
#   5. nothing of the brand is in the server zip itself (an upgrade can't bring a folder that replaces it)
#   CWBA-1496: at 2 the Keycloak login theme JAR downloaded from the server installs on Keycloak 26 and shows the brand
#   CWBA-1484: at 1, 2 and 3 the sign-in page (/pentaho/Login, its HTML as served, no JavaScript) shows Helix's name, mark
#   and favicon, then the brand's name, logo, favicon, colours and notice; its language switch still works
#
#   ci-brand-upgrade.sh <this build's zip> <work folder>
#
# HELIX_ADMIN_USER and HELIX_ADMIN_PASSWORD: the test server's administrator (as helix-e2e's jobs). The server is
# polled signed out while it starts (the public brand needs no sign-in); credentials are used only once it is up.
# Ports: PENTAHO_E2E_PORT (8080), PENTAHO_E2E_SHUTDOWN_PORT (8005).
set -uo pipefail

ZIP=$1
WORK=$2
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/.." && pwd)
PORT=${PENTAHO_E2E_PORT:-8080}
SHUTDOWN_PORT=${PENTAHO_E2E_SHUTDOWN_PORT:-8005}
TIMEOUT=${PENTAHO_E2E_TIMEOUT:-900}
BASE="http://localhost:$PORT/pentaho"
ADMIN="${HELIX_ADMIN_USER:?HELIX_ADMIN_USER is not set}:${HELIX_ADMIN_PASSWORD:?HELIX_ADMIN_PASSWORD is not set}"

fail() { echo "::error title=Brand upgrade::$*"; exit 1; }
step() { echo; echo "== $*"; }

rm -rf "$WORK" && mkdir -p "$WORK" || fail "cannot create $WORK"
WORK=$(cd "$WORK" && pwd)
ZIP=$( cd "$(dirname "$ZIP")" && printf '%s/%s' "$(pwd)" "$(basename "$ZIP")" ) || fail "no zip $ZIP"

# --- server control (as ci-connections-upgrade.sh) -------------------------------------------------------------------
export JAVA_XMS=1024m JAVA_XMX=${JAVA_XMX:-3072m}
SRV=""
running=""
stop() {
  if [ -n "$running" ]; then
    ( cd "$SRV" && ./stop-pentaho.sh >/dev/null 2>&1 )
    for (( i = 0; i < 120; i += 2 )); do
      (exec 3<>"/dev/tcp/localhost/$PORT") 2>/dev/null || { running=""; break; }
      sleep 2
    done
    [ -z "$running" ] || fail "the server still answers on port $PORT 120s after stop-pentaho.sh"
  fi
  return 0
}
trap stop EXIT

ports() {  # move $SRV to this test's ports
  sed -i.bak -e "s/port=\"8080\"/port=\"$PORT\"/" -e "s/port=\"8005\"/port=\"$SHUTDOWN_PORT\"/" "$SRV/tomcat/conf/server.xml"
  sed -i.bak -e "s#localhost:8080#localhost:$PORT#g" "$SRV/pentaho-solutions/system/server.properties"
}

start() {
  local logs="$SRV/tomcat/logs"
  mkdir -p "$logs" && : > "$logs/catalina.out"
  ( cd "$SRV" && ./start-pentaho.sh >/dev/null ) || fail "start-pentaho.sh failed"
  running=yes
  for (( i = 0; i < TIMEOUT; i += 5 )); do
    if grep -q 'Context \[/pentaho\] startup failed\|One or more listeners failed to start' "$logs/catalina.out" 2>/dev/null; then
      tail -80 "$logs/catalina.out"; fail "the webapp failed to start"
    fi
    if grep -q 'Server startup in' "$logs/catalina.out" 2>/dev/null \
      && grep -qE 'Helix BI Platform started in|The system has finished initializing' "$SRV/tomcat/logs/pentaho.log" 2>/dev/null \
      && [ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/helix/brand")" = 200 ]; then
      return 0
    fi
    sleep 5
  done
  tail -80 "$logs/catalina.out" 2>/dev/null
  fail "the server did not finish starting within ${TIMEOUT}s"
}

# --- calls ----------------------------------------------------------------------------------------------------------
# signed out
public() { curl -sS --fail -H 'Accept: application/json' "$BASE/api/helix/$1"; }
# signed in as the administrator, with a session (for the CSRF token) kept in a cookie jar
JAR="$WORK/cookies"
admin_get() { curl -sS --fail -b "$JAR" -c "$JAR" -u "$ADMIN" -H 'Accept: application/json' "$BASE/api/helix/$1"; }
csrf() {  # <url>: prints "header: token"
  curl -sS -D - -o /dev/null -b "$JAR" -c "$JAR" -u "$ADMIN" "$BASE/api/csrf/token?url=$BASE/api/helix/$1" \
    | tr -d '\r' | awk -F': ' 'tolower($1)=="x-csrf-header"{h=$2} tolower($1)=="x-csrf-token"{t=$2} END{if(h&&t)print h": "t}'
}
field() { python3 -c 'import json,sys; d=json.load(sys.stdin); print(eval("d"+sys.argv[1]))' "$1"; }

# what the public brand says, in one line, for comparing before and after
fingerprint() {
  local brand
  brand=$(public brand) || fail "GET /api/helix/brand failed"
  python3 -c '
import json,sys
d=json.load(sys.stdin)
print(d["revision"], d["hash"], d["isDefault"], d["name"], d["logos"]["mark"], d["logos"]["favicon"])' <<< "$brand"
}

# the sign-in page's HTML as served (no JavaScript), signed out and without a session
signin_page() { curl -sS --fail -H 'Accept-Language: en' "$BASE/Login?local=1$1" -o "$WORK/login.html" || fail "GET /pentaho/Login failed"; }
# screenshots of the sign-in page (no JavaScript needed to draw it, but the browser runs it), light and dark
shot() {  # <name>
  [ -n "${BRAND_SHOTS:-}" ] || return 0
  mkdir -p "$BRAND_SHOTS"
  for scheme in light dark; do
    npx --yes playwright@1.65.1 screenshot --viewport-size=1280,800 --color-scheme=$scheme \
      "$BASE/Login?local=1" "$BRAND_SHOTS/signin-$1-$scheme.png" >/dev/null 2>&1 \
      || echo "::warning::no $scheme screenshot of the sign-in page ($1)"
  done
  return 0
}
check_signin_default() {
  shot helix
  signin_page ""
  grep -q '<title>Helix ' "$WORK/login.html" || fail "the default sign-in page's title doesn't name Helix"
  grep -q 'href="/pentaho-style/favicon.ico"' "$WORK/login.html" || fail "the default sign-in page lost its favicon"
  grep -q 'M7 2c0 5 10 5 10 10' "$WORK/login.html" || fail "the default sign-in page lost the Helix mark"
  grep -q 'svg.art{display:none}' "$WORK/login.html" && fail "the default sign-in page has brand styles"
  grep -q '{product}' "$WORK/login.html" && fail "the sign-in page shows {product}"
  return 0
}
check_signin_brand() {  # <name> [screenshot name]
  [ -n "${2:-}" ] && shot "$2"
  signin_page ""
  grep -qF "<title>$1 " "$WORK/login.html" || fail "the sign-in page's title doesn't name $1"
  grep -qF "Sign in to $1" "$WORK/login.html" || fail "the sign-in page's heading doesn't name $1"
  grep -qE '<link rel="icon" href="/pentaho/api/helix/brand/assets/[0-9a-f]{32}\.png"' "$WORK/login.html" || fail "no brand favicon"
  grep -qE '<img src="/pentaho/api/helix/brand/assets/[0-9a-f]{32}\.png" alt="">' "$WORK/login.html" || fail "no brand mark"
  grep -q -- '--accent:#7a1fa2;' "$WORK/login.html" || fail "the sign-in page doesn't have the brand's accent"
  grep -q 'M7 2c0 5 10 5 10 10' "$WORK/login.html" && fail "the branded sign-in page still shows the Helix mark"
  grep -q '{product}' "$WORK/login.html" && fail "the sign-in page shows {product}"
  # CWBA-1457: the language switch still works, with the brand's name
  signin_page "&lang=de"
  grep -q '<html lang="de">' "$WORK/login.html" || fail "the sign-in page's language switch broke"
  grep -qF "Bei $1 anmelden" "$WORK/login.html" || fail "the German sign-in page doesn't name $1"
  return 0
}

check_served() {  # the brand's files and style sheet, signed out
  local brand css mark
  brand=$(public brand) || fail "GET /api/helix/brand failed"
  mark=$(field '["logos"]["mark"]' <<< "$brand")
  [ "$mark" != None ] || fail "the published brand has no mark"
  code=$(curl -s -o "$WORK/mark.png" -w '%{http_code}' "http://localhost:$PORT$mark")
  [ "$code" = 200 ] || fail "the mark $mark answers $code"
  head -c 8 "$WORK/mark.png" | od -An -tx1 | tr -d ' \n' | grep -q '^89504e470d0a1a0a' || fail "the mark is not a PNG"
  css=$(curl -sS --fail "$BASE/api/helix/brand.css") || fail "GET /api/helix/brand.css failed"
  grep -q -- '--hx-accent: #7a1fa2' <<< "$css" || fail "brand.css doesn't have the pack's accent: $(head -5 <<< "$css")"
}

# --- 1. a new server: the Helix default ------------------------------------------------------------------------------
step "1. a new server serves the Helix default"
mkdir -p "$WORK/a" && unzip -q "$ZIP" -d "$WORK/a" || fail "cannot unzip $ZIP"
SRV="$WORK/a/pentaho-server"
[ -e "$SRV/pentaho-solutions/system/helix-brand" ] && fail "the server zip has a helix-brand folder"
ports
start
before=$(fingerprint)
echo "default: $before"
[ "$(cut -d' ' -f1-3 <<< "$before")" = "0 0000000000000000 True" ] || fail "a new server doesn't serve the Helix default: $before"
check_signin_default

# --- 2. publish a pack ----------------------------------------------------------------------------------------------
step "2. import and publish lakeside-health"
( cd "$REPO/docs/brand/samples/lakeside-health" && zip -q -r "$WORK/lakeside-health.zip" . ) || fail "cannot zip the sample"
admin_get brand/status >/dev/null || fail "the administrator can't read /api/helix/brand/status"
h=$(csrf brand/import); [ -n "$h" ] || fail "no CSRF token"
code=$(curl -sS -o "$WORK/import.json" -w '%{http_code}' -b "$JAR" -c "$JAR" -u "$ADMIN" -H "$h" \
  -F "file=@$WORK/lakeside-health.zip;type=application/zip" "$BASE/api/helix/brand/import")
[ "$code" = 200 ] || fail "import answered $code: $(cat "$WORK/import.json")"
h=$(csrf brand/publish)
code=$(curl -sS -o "$WORK/publish.json" -w '%{http_code}' -b "$JAR" -c "$JAR" -u "$ADMIN" -H "$h" \
  -H 'Content-Type: application/json' -d '{"expectedRevision":0}' "$BASE/api/helix/brand/publish")
[ "$code" = 200 ] || fail "publish answered $code: $(cat "$WORK/publish.json")"
published=$(fingerprint)
echo "published: $published"
[ "$(cut -d' ' -f1,3 <<< "$published")" = "1 False" ] || fail "revision 1 is not served: $published"
check_served
NAME=$(public brand | field '["name"]')
check_signin_brand "$NAME" lakeside-health
revisions=$(admin_get brand/revisions | field '[0]["revision"]')
[ "$revisions" = 1 ] || fail "the revisions don't start at 1: $revisions"
grep -rq 'brand publish by' "$SRV/tomcat/logs/" 2>/dev/null || echo "::warning::no helix.audit.brand line in the logs"
# CWBA-1496, CWBA-1512: the Keycloak login and account themes made from it install on Keycloak 26 and show the brand
code=$(curl -sS -o "$WORK/helix-brand-theme.jar" -w '%{http_code}' -b "$JAR" -c "$JAR" -u "$ADMIN" \
  "$BASE/api/helix/brand/keycloak-theme.jar")
[ "$code" = 200 ] || fail "keycloak-theme.jar answered $code"
bash "$REPO/.github/ci-keycloak-theme.sh" "$WORK/helix-brand-theme.jar" "$WORK/keycloak" "$NAME" "${BRAND_SHOTS:-}" \
  || fail "the Keycloak theme check failed"

# --- 3. the upgrade in place ----------------------------------------------------------------------------------------
step "3. the same build unzipped over the server (an upgrade in place)"
stop
unzip -q -o "$ZIP" -d "$WORK/a" || fail "cannot unzip over the server"
ports
start
after=$(fingerprint)
echo "after the upgrade: $after"
[ "$after" = "$published" ] || fail "the upgrade changed the brand: was $published, now $after"
check_served
check_signin_brand "$NAME"
[ "$(admin_get brand/revisions | field '[0]["revision"]')" = 1 ] || fail "the revisions changed"
[ "$(admin_get brand/status | field '["problem"]')" = None ] || fail "the status reports a problem after the upgrade"

# --- 4. the backup: a copy of the folder, on a fresh server ---------------------------------------------------------
step "4. a fresh server with HELIX_BRAND_DIR naming a backup of the folder"
stop
cp -R "$SRV/pentaho-solutions/system/helix-brand" "$WORK/brand-backup" || fail "cannot copy the brand folder"
mkdir -p "$WORK/b" && unzip -q "$ZIP" -d "$WORK/b" || fail "cannot unzip $ZIP"
SRV="$WORK/b/pentaho-server"
ports
export HELIX_BRAND_DIR="$WORK/brand-backup"
start
restored=$(fingerprint)
echo "from the backup: $restored"
[ "$restored" = "$published" ] || fail "the backup doesn't give the same brand: was $published, now $restored"
check_served
[ -e "$SRV/pentaho-solutions/system/helix-brand" ] && fail "with HELIX_BRAND_DIR set the server wrote system/helix-brand"
stop
unset HELIX_BRAND_DIR

step "the brand was kept by the upgrade and the backup"
