#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-977: a throwaway mail catcher (Mailpit) for the schedule e-mail tests, in Docker.
#   eval "$(e2e-suite/harness/mailpit.sh up)"   starts it and prints E2E_SMTP_HOST, E2E_SMTP_PORT and E2E_MAILPIT_URL
#   e2e-suite/harness/mailpit.sh down           stops and removes it
# E2E_SMTP_PORT (8974), E2E_MAILPIT_PORT (8975) and E2E_MAILPIT_CONTAINER (helix-e2e-mailpit) pick the ports and name.
set -euo pipefail
SMTP=${E2E_SMTP_PORT:-8974}
API=${E2E_MAILPIT_PORT:-8975}
NAME=${E2E_MAILPIT_CONTAINER:-helix-e2e-mailpit}
IMAGE=${E2E_MAILPIT_IMAGE:-axllent/mailpit:v1.31.4}
fail() { echo "mailpit.sh: $*" >&2; exit 1; }

up() {
  docker inspect "$NAME" >/dev/null 2>&1 && fail "container $NAME exists: run mailpit.sh down first"
  local p
  for p in "$SMTP" "$API"; do ! lsof -nP -iTCP:"$p" -sTCP:LISTEN >/dev/null 2>&1 || fail "port $p is in use"; done
  docker run -d --name "$NAME" -p "127.0.0.1:$SMTP:1025" -p "127.0.0.1:$API:8025" -e MP_SMTP_AUTH_ACCEPT_ANY=1 \
    -e MP_SMTP_AUTH_ALLOW_INSECURE=1 "$IMAGE" >/dev/null
  local i
  for (( i = 0; i < 60; i++ )); do
    curl -fsS "http://127.0.0.1:$API/api/v1/info" >/dev/null 2>&1 && break
    sleep 1
  done
  (( i < 60 )) || { docker logs --tail 40 "$NAME" >&2; fail "Mailpit did not start"; }
  echo "export E2E_SMTP_HOST=localhost E2E_SMTP_PORT=$SMTP E2E_MAILPIT_URL=http://localhost:$API"
}

down() {
  docker rm -f "$NAME" >/dev/null 2>&1 || true
}

case "${1:-}" in
  up) up ;;
  down) down ;;
  *) fail "usage: mailpit.sh up | down" ;;
esac
