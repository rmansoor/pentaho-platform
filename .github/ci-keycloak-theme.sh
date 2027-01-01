#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2027 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-1496: the Keycloak login theme the server makes from the brand pack installs and shows on Keycloak 26.
#
#   ci-keycloak-theme.sh <helix-brand theme jar> <work folder> <brand name> [screenshot folder]
#
# Starts Keycloak (KEYCLOAK_IMAGE, default quay.io/keycloak/keycloak:26.4.0, as helix-sso's tests) with the JAR in its
# providers folder and a test realm whose login theme is helix-brand, then reads the realm's sign-in page signed out:
# the page links the theme's style sheet, its title is the brand's name, and the style sheet, logo and favicon are
# served. No user, no administrator: nothing signs in. With a screenshot folder it keeps light and dark screenshots
# there (keycloak-light.png, keycloak-dark.png; Playwright as the sign-in screenshots). The container is removed at
# the end.
set -euo pipefail

JAR_FILE="$1"
WORK="$2"
BRAND_NAME="$3"
SHOT="${4:-}"
IMAGE="${KEYCLOAK_IMAGE:-quay.io/keycloak/keycloak:26.4.0}"
PORT="${KEYCLOAK_THEME_PORT:-8182}"
NAME="helix-brand-theme-check"

fail() { echo "::error title=Keycloak theme::$*"; docker logs --tail 60 "$NAME" 2>&1 || true; exit 1; }
mkdir -p "$WORK/import" "$WORK/providers"
cp "$JAR_FILE" "$WORK/providers/helix-brand.jar"
cat > "$WORK/import/brand-test-realm.json" <<'JSON'
{ "realm": "brand-test", "enabled": true, "loginTheme": "helix-brand" }
JSON
chmod 755 "$WORK/import" "$WORK/providers"
chmod 644 "$WORK/import/brand-test-realm.json" "$WORK/providers/helix-brand.jar"

docker rm -f "$NAME" >/dev/null 2>&1 || true
trap 'docker rm -f "$NAME" >/dev/null 2>&1 || true' EXIT
docker run -d --name "$NAME" -p "127.0.0.1:$PORT:8080" \
  -v "$WORK/import:/opt/keycloak/data/import:ro" -v "$WORK/providers:/opt/keycloak/providers:ro" \
  "$IMAGE" start-dev --import-realm >/dev/null
KC="http://127.0.0.1:$PORT"
for _ in $(seq 1 $(( ${KEYCLOAK_WAIT:-180} / 2 ))); do
  curl -fs -o /dev/null "$KC/realms/brand-test/.well-known/openid-configuration" && break
  sleep 2
done
curl -fs -o /dev/null "$KC/realms/brand-test/.well-known/openid-configuration" || fail "Keycloak did not start"

REDIRECT="$KC/realms/brand-test/account/"
# account-console needs PKCE; any well-formed challenge shows the page (nothing signs in)
LOGIN="$KC/realms/brand-test/protocol/openid-connect/auth?client_id=account-console&response_type=code&scope=openid"
LOGIN="$LOGIN&code_challenge_method=S256&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&redirect_uri=$(python3 -c 'import sys,urllib.parse;print(urllib.parse.quote(sys.argv[1],safe=""))' "$REDIRECT")"
curl -sS --fail -H 'Accept-Language: en' "$LOGIN" -o "$WORK/login.html" || fail "the sign-in page can't be read"

css=$(grep -o '/resources/[^"]*/login/helix-brand/css/helix-brand\.css' "$WORK/login.html" | head -1 || true)
[ -n "$css" ] || fail "the sign-in page does not link the helix-brand style sheet"
res="${css%/css/helix-brand.css}"
python3 - "$WORK/login.html" "$BRAND_NAME" <<'PY' || fail "the sign-in page's title is not the brand's name"
import html, re, sys
page = open(sys.argv[1], encoding="utf-8").read()
title = re.search(r"<title>(.*?)</title>", page, re.S)
assert title and html.unescape(title.group(1)).strip() == sys.argv[2], title and title.group(1)
PY
for f in css/helix-brand.css img/favicon.ico; do
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$KC$res/$f")" = 200 ] || fail "$res/$f is not served"
done
if unzip -l "$JAR_FILE" | grep -q 'resources/img/logo.png'; then
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$KC$res/img/logo.png")" = 200 ] || fail "the logo is not served"
fi
curl -sS --fail "$KC$css" | grep -q -- '--pf-v5-global--primary-color--100: var(--hx-accent);' \
  || fail "the style sheet is not the brand's"
echo "Keycloak $IMAGE shows the helix-brand login theme: $css"

if [ -n "$SHOT" ]; then
  mkdir -p "$SHOT"
  for scheme in light dark; do
    npx --yes playwright@1.65.1 screenshot --color-scheme="$scheme" --viewport-size=1280,800 \
      "$LOGIN" "$SHOT/keycloak-$scheme.png" >/dev/null 2>&1 \
      || echo "::warning title=Keycloak theme::no $scheme screenshot"
  done
fi
