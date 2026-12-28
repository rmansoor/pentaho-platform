#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# Test identity provider for the Helix SSO plugin: Keycloak in a container, realm "helix".
#
#   HELIX_URL=http://localhost:8080 ./keycloak.sh up     # start (and import the realm)
#   ./keycloak.sh down                                   # stop and remove the container
#
# Users (passwords <name>-e2e-pw): alice (helix-analysts), carol (helix-admins), suzy (helix-analysts;
# same name as the sample server's local user, so SSO must refuse her unless linked).
# Client "helix-server"; its secret is HELIX_SSO_KEYCLOAK_SECRET, or generated once and kept in
# .client-secret next to this script (git-ignored). Point the plugin at it with
#   sso.registration.keycloak.client-secret=env:HELIX_SSO_KEYCLOAK_SECRET
# Client "helix-server-key": the same sign-in with a private key instead of a secret (private_key_jwt); the key is
# generated into .client-key.p12 (git-ignored), and its password is the client secret.
# Client "helix-automation": a service account for bearer-token checks (client credentials); its secret
# is generated into .automation-secret (keycloak.sh secret automation). Client "helix-cli": a public
# client allowing the password grant, for tests only. All three put helix-server in the token audience.
# Keycloak listens on 127.0.0.1:${KEYCLOAK_PORT:-8180} (not 8080, which the server or Docker often has).
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
NAME="${KEYCLOAK_CONTAINER:-helix-sso-keycloak}"
PORT="${KEYCLOAK_PORT:-8180}"
IMAGE="${KEYCLOAK_IMAGE:-quay.io/keycloak/keycloak:26.4.0}"
HELIX_URL="${HELIX_URL:-http://localhost:8080}"

automation_secret() {
  [ -s "$HERE/.automation-secret" ] || (umask 077; openssl rand -hex 24 > "$HERE/.automation-secret")
  cat "$HERE/.automation-secret"
}

secret() {
  if [ -n "${HELIX_SSO_KEYCLOAK_SECRET:-}" ]; then
    printf '%s' "$HELIX_SSO_KEYCLOAK_SECRET"
  else
    [ -s "$HERE/.client-secret" ] || (umask 077; openssl rand -hex 24 > "$HERE/.client-secret")
    cat "$HERE/.client-secret"
  fi
}

# The key of client "helix-server-key" (private_key_jwt): .client-key.p12, opened with the client secret.
client_key() {
  if [ ! -s "$HERE/.client-key.p12" ]; then
    (
      umask 077
      KEY="$(mktemp)"
      trap 'rm -f "$KEY"' EXIT
      openssl req -x509 -newkey rsa:2048 -nodes -days 365 -subj /CN=helix-server-key -keyout "$KEY" -out "$HERE/.client-key.crt" 2>/dev/null
      P12_PASSWORD="$(secret)" openssl pkcs12 -export -inkey "$KEY" -in "$HERE/.client-key.crt" -out "$HERE/.client-key.p12" -passout env:P12_PASSWORD
    )
  fi
}

case "${1:-}" in
  up)
    client_key
    if docker ps -a --format '{{.Names}}' | grep -qx "$NAME"; then
      echo "Container $NAME exists; starting it (run '$0 down' first to re-import the realm)."
      docker start "$NAME" >/dev/null
    else
      IMPORT="$(mktemp -d)"
      trap 'rm -rf "$IMPORT"' EXIT
      CLIENT_SECRET="$(secret)" AUTOMATION_SECRET="$(automation_secret)" CLIENT_CERTIFICATE="$(grep -v -- ----- "$HERE/.client-key.crt" | tr -d '\n')" HELIX_URL="$HELIX_URL" python3 - "$HERE/helix-realm.template.json" "$IMPORT/helix-realm.json" <<'PY'
import os, sys
text = open(sys.argv[1]).read()
for key in ("CLIENT_SECRET", "AUTOMATION_SECRET", "CLIENT_CERTIFICATE", "HELIX_URL"):
    text = text.replace("${" + key + "}", os.environ[key])
open(sys.argv[2], "w").write(text)
PY
      # the container's keycloak user (another uid) must read the folder too: mktemp -d makes it 700 (on Linux this
      # matters; Docker Desktop on macOS ignores it)
      chmod 755 "$IMPORT"
      chmod 644 "$IMPORT/helix-realm.json"
      docker run -d --name "$NAME" -p "127.0.0.1:$PORT:8080" \
        -e KC_BOOTSTRAP_ADMIN_USERNAME=admin -e "KC_BOOTSTRAP_ADMIN_PASSWORD=$(openssl rand -hex 16)" \
        -v "$IMPORT:/opt/keycloak/data/import:ro" "$IMAGE" start-dev --import-realm >/dev/null
    fi
    # KEYCLOAK_WAIT: seconds to wait for the realm (Keycloak 26 with a realm import is slow on a small CI machine)
    for _ in $(seq 1 $(( ${KEYCLOAK_WAIT:-180} / 2 ))); do
      if curl -fs -o /dev/null "http://127.0.0.1:$PORT/realms/helix/.well-known/openid-configuration"; then
        echo "Keycloak is up: issuer http://localhost:$PORT/realms/helix (redirects allowed for $HELIX_URL)"
        exit 0
      fi
      sleep 2
    done
    echo "Keycloak did not come up within ${KEYCLOAK_WAIT:-180}s; the last lines of docker logs $NAME:" >&2
    docker logs --tail 80 "$NAME" >&2 2>&1 || true
    exit 1
    ;;
  down)
    docker rm -f "$NAME" >/dev/null 2>&1 || true
    echo "Removed $NAME"
    ;;
  secret)
    # for: export HELIX_SSO_KEYCLOAK_SECRET="$(./keycloak.sh secret)"; "secret automation" for helix-automation
    if [ "${2:-}" = "automation" ]; then automation_secret; else secret; fi
    ;;
  *)
    echo "usage: $0 up|down|secret" >&2
    exit 2
    ;;
esac
