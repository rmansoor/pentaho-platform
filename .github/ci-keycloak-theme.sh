#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2027 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-1496, CWBA-1512, CWBA-1513: the Keycloak login, account and e-mail themes the server makes from the brand pack
# install and show on Keycloak 26.
#
#   ci-keycloak-theme.sh <helix-brand theme jar> <work folder> <brand name> [screenshot folder]
#
# Starts Keycloak (KEYCLOAK_IMAGE, default quay.io/keycloak/keycloak:26.4.0, as helix-sso's tests) with the JAR in its
# providers folder and a test realm whose login and account themes are helix-brand, then reads the realm's sign-in
# page and account console page signed out: each links its theme's style sheet, its title is the brand's name, and the
# style sheet, logo and favicon are served. No administrator. With a screenshot folder it keeps light and dark
# screenshots there (keycloak-light.png, keycloak-dark.png, keycloak-account-light.png, keycloak-account-dark.png;
# Playwright as the sign-in screenshots); for the account console one test user signs in, with a password made up for
# this run only. For e-mail, a Mailpit container (MAILPIT_IMAGE) catches the password-reset e-mail Keycloak sends the
# test user, and the check reads its HTML: the brand's layout, name and logo link (served), plus keycloak-email.png.
# The containers and their network are removed at the end.
set -euo pipefail

JAR_FILE="$1"
WORK="$2"
BRAND_NAME="$3"
SHOT="${4:-}"
IMAGE="${KEYCLOAK_IMAGE:-quay.io/keycloak/keycloak:26.4.0}"
PORT="${KEYCLOAK_THEME_PORT:-8182}"
NAME="helix-brand-theme-check"
MAIL_NAME="helix-brand-theme-mail"
NET="helix-brand-theme-net"
MAILPIT_IMAGE="${MAILPIT_IMAGE:-axllent/mailpit:v1.31.4}"
MAIL_PORT="${KEYCLOAK_MAIL_PORT:-8187}"

fail() { echo "::error title=Keycloak theme::$*"; docker logs --tail 60 "$NAME" 2>&1 || true; exit 1; }
mkdir -p "$WORK/import" "$WORK/providers"
cp "$JAR_FILE" "$WORK/providers/helix-brand.jar"
# the test user's password: random, for this container only, never printed
USER_PW=$(openssl rand -hex 16)
cat > "$WORK/import/brand-test-realm.json" <<JSON
{ "realm": "brand-test", "enabled": true, "loginTheme": "helix-brand", "accountTheme": "helix-brand",
  "emailTheme": "helix-brand", "resetPasswordAllowed": true,
  "smtpServer": { "host": "$MAIL_NAME", "port": "1025", "from": "brand-check@example.invalid" },
  "users": [ { "username": "brand-check", "enabled": true, "email": "brand-check@example.invalid",
    "emailVerified": true, "firstName": "Brand", "lastName": "Check",
    "credentials": [ { "type": "password", "value": "$USER_PW", "temporary": false } ],
    "clientRoles": { "account": [ "manage-account", "view-profile" ] } } ] }
JSON
chmod 755 "$WORK/import" "$WORK/providers"
chmod 644 "$WORK/import/brand-test-realm.json" "$WORK/providers/helix-brand.jar"

cleanup() {
  docker rm -f "$NAME" "$MAIL_NAME" >/dev/null 2>&1 || true
  docker network rm "$NET" >/dev/null 2>&1 || true
  rm -f "$WORK/import/brand-test-realm.json"
}
docker rm -f "$NAME" "$MAIL_NAME" >/dev/null 2>&1 || true
docker network rm "$NET" >/dev/null 2>&1 || true
trap cleanup EXIT
docker network create "$NET" >/dev/null
docker run -d --name "$MAIL_NAME" --network "$NET" -p "127.0.0.1:$MAIL_PORT:8025" "$MAILPIT_IMAGE" >/dev/null
docker run -d --name "$NAME" --network "$NET" -p "127.0.0.1:$PORT:8080" \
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

# CWBA-1512: the account console (keycloak.v3) page, signed out, is the theme's
curl -sS --fail -H 'Accept-Language: en' "$REDIRECT" -o "$WORK/account.html" || fail "the account page can't be read"
acss=$(grep -o '/resources/[^"]*/account/helix-brand/css/helix-brand\.css' "$WORK/account.html" | head -1 || true)
[ -n "$acss" ] || fail "the account page does not link the helix-brand style sheet"
ares="${acss%/css/helix-brand.css}"
python3 - "$WORK/account.html" "$BRAND_NAME" <<'PY' || fail "the account page's title is not the brand's name"
import html, re, sys
page = open(sys.argv[1], encoding="utf-8").read()
title = re.search(r"<title>(.*?)</title>", page, re.S)
assert title and html.unescape(title.group(1)).strip() == sys.argv[2], title and title.group(1)
PY
for f in css/helix-brand.css img/favicon.ico; do
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$KC$ares/$f")" = 200 ] || fail "$ares/$f is not served"
done
if unzip -l "$JAR_FILE" | grep -q 'account/resources/img/logo.png'; then
  grep -q '"logo": "/img/logo.png"' "$WORK/account.html" || fail "the account page does not use the logo"
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$KC$ares/img/logo.png")" = 200 ] || fail "the account logo is not served"
fi
curl -sS --fail "$KC$acss" | grep -q -- '--pf-v5-c-masthead--BackgroundColor: var(--hx-rail-bg);' \
  || fail "the account style sheet is not the brand's"
echo "Keycloak $IMAGE shows the helix-brand account theme: $acss"

# CWBA-1513: the password-reset e-mail, asked for signed out, comes in the brand's layout
MAIL="http://127.0.0.1:$MAIL_PORT"
CJ="$WORK/reset-cookies.txt"
rm -f "$CJ"
curl -sS -c "$CJ" -b "$CJ" -H 'Accept-Language: en' "$LOGIN" -o "$WORK/reset-login.html" || fail "no sign-in page for the reset"
reset=$(python3 -c 'import html,re,sys;m=re.search(r"href=\"([^\"]*reset-credentials[^\"]*)\"",open(sys.argv[1]).read());print(html.unescape(m.group(1)) if m else "")' "$WORK/reset-login.html")
[ -n "$reset" ] || fail "the sign-in page has no forgot-password link"
case "$reset" in http*) ;; *) reset="$KC$reset" ;; esac
curl -sS -c "$CJ" -b "$CJ" -H 'Accept-Language: en' "$reset" -o "$WORK/reset.html" || fail "the reset page can't be read"
raction=$(python3 -c 'import html,re,sys;m=re.search(r"<form[^>]*action=\"([^\"]+)\"",open(sys.argv[1]).read());print(html.unescape(m.group(1)) if m else "")' "$WORK/reset.html")
[ -n "$raction" ] || fail "the reset page has no form"
curl -sS -o /dev/null -c "$CJ" -b "$CJ" --data-urlencode "username=brand-check" "$raction" || fail "the reset was refused"
rm -f "$CJ"
mail_id=""
for _ in $(seq 1 15); do
  mail_id=$(curl -s "$MAIL/api/v1/messages" | python3 -c 'import json,sys;m=json.load(sys.stdin)["messages"];print(m[0]["ID"] if m else "")' || true)
  [ -n "$mail_id" ] && break
  sleep 2
done
[ -n "$mail_id" ] || fail "Keycloak sent no e-mail"
curl -sS --fail "$MAIL/api/v1/message/$mail_id" | python3 -c 'import json,sys;print(json.load(sys.stdin)["HTML"])' \
  > "$WORK/email.html" || fail "the e-mail can't be read"
python3 - "$WORK/email.html" "$BRAND_NAME" <<'PY' || fail "the e-mail is not in the brand's layout"
import html, sys
page = open(sys.argv[1], encoding="utf-8").read()
assert 'role="presentation"' in page and "border-top:4px solid #" in page, "no brand layout"
assert html.escape(sys.argv[2], quote=True) in page or sys.argv[2] in html.unescape(page), "no brand name"
PY
if unzip -l "$JAR_FILE" | grep -q 'email/resources/img/logo.png'; then
  logo=$(grep -o 'src="[^"]*/email/helix-brand/img/logo\.png"' "$WORK/email.html" | head -1 | sed 's/^src="//; s/"$//')
  [ -n "$logo" ] || fail "the e-mail does not show the logo"
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$logo")" = 200 ] || fail "the e-mail's logo $logo is not served"
fi
echo "Keycloak $IMAGE sends e-mails in the helix-brand layout"

if [ -n "$SHOT" ]; then
  mkdir -p "$SHOT"
  for scheme in light dark; do
    npx --yes playwright@1.65.1 screenshot --color-scheme="$scheme" --viewport-size=1280,800 \
      "$LOGIN" "$SHOT/keycloak-$scheme.png" >/dev/null 2>&1 \
      || echo "::warning title=Keycloak theme::no $scheme screenshot"
  done
  # the account console needs a signed-in user: sign in with curl, hand the cookies to Playwright
  CJ="$WORK/account-cookies.txt"
  rm -f "$CJ"
  curl -sS -c "$CJ" -b "$CJ" -H 'Accept-Language: en' "$LOGIN" -o "$WORK/login-form.html" || true
  action=$(python3 -c 'import html,re,sys;m=re.search(r"<form[^>]*id=\"kc-form-login\"[^>]*action=\"([^\"]+)\"",open(sys.argv[1]).read());print(html.unescape(m.group(1)) if m else "")' "$WORK/login-form.html")
  if [ -n "$action" ]; then
    curl -sS -o /dev/null -c "$CJ" -b "$CJ" --data-urlencode "username=brand-check" \
      --data-urlencode "password=$USER_PW" "$action" || true
  fi
  python3 - "$CJ" "$WORK/account-state.json" <<'PY' || true
import json, sys
cookies = []
for line in open(sys.argv[1]):
    http_only = line.startswith("#HttpOnly_")
    if http_only:
        line = line[len("#HttpOnly_"):]
    if not line.strip() or line.startswith("#"):
        continue
    domain, _, path, secure, expires, name, value = line.rstrip("\n").split("\t")
    cookies.append({"name": name, "value": value, "domain": domain, "path": path, "expires": int(expires) or -1,
                    "httpOnly": http_only, "secure": secure == "TRUE", "sameSite": "Lax"})
json.dump({"cookies": cookies, "origins": []}, open(sys.argv[2], "w"))
PY
  if grep -q KEYCLOAK_IDENTITY "$WORK/account-state.json" 2>/dev/null; then
    for scheme in light dark; do
      npx --yes playwright@1.65.1 screenshot --color-scheme="$scheme" --viewport-size=1280,800 \
        --load-storage="$WORK/account-state.json" --wait-for-selector='text=Personal info' --wait-for-timeout=1500 \
        "$REDIRECT" "$SHOT/keycloak-account-$scheme.png" >/dev/null 2>&1 \
        || echo "::warning title=Keycloak theme::no account $scheme screenshot"
    done
  else
    echo "::warning title=Keycloak theme::the test user could not sign in; no account screenshots"
  fi
  rm -f "$CJ" "$WORK/account-state.json"
  npx --yes playwright@1.65.1 screenshot --viewport-size=800,700 "file://$WORK/email.html" \
    "$SHOT/keycloak-email.png" >/dev/null 2>&1 || echo "::warning title=Keycloak theme::no e-mail screenshot"
fi
