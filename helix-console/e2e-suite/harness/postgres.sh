#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-978: a throwaway PostgreSQL for the data source tests, in Docker.
#   eval "$(e2e-suite/harness/postgres.sh up)"   starts it, seeds it, and prints the E2E_PG_* variables to export
#   e2e-suite/harness/postgres.sh down           stops and removes it
# The password is made up for each start and only printed for the caller's environment; it is never written to a file.
# E2E_PG_PORT (8972) and E2E_PG_CONTAINER (helix-e2e-postgres) pick the port and the container's name.
set -euo pipefail
PORT=${E2E_PG_PORT:-8972}
NAME=${E2E_PG_CONTAINER:-helix-e2e-postgres}
IMAGE=${E2E_PG_IMAGE:-postgres:16}
fail() { echo "postgres.sh: $*" >&2; exit 1; }

up() {
  docker inspect "$NAME" >/dev/null 2>&1 && fail "container $NAME exists: run postgres.sh down first"
  ! lsof -nP -iTCP:"$PORT" -sTCP:LISTEN >/dev/null 2>&1 || fail "port $PORT is in use"
  local password; password=$(openssl rand -hex 12)
  docker run -d --name "$NAME" -p "127.0.0.1:$PORT:5432" -e POSTGRES_USER=e2e -e POSTGRES_DB=e2e \
    -e POSTGRES_PASSWORD="$password" "$IMAGE" >/dev/null
  local i
  for (( i = 0; i < 60; i++ )); do
    docker exec "$NAME" pg_isready -U e2e -d e2e -h 127.0.0.1 >/dev/null 2>&1 && break
    sleep 1
  done
  (( i < 60 )) || { docker logs --tail 40 "$NAME" >&2; fail "PostgreSQL did not start"; }
  docker exec -i "$NAME" psql -q -v ON_ERROR_STOP=1 -U e2e -d e2e -h 127.0.0.1 >/dev/null <<'SQL'
CREATE TABLE e2e_orders (id integer PRIMARY KEY, region text NOT NULL, product text NOT NULL, units integer NOT NULL, amount numeric(10,2) NOT NULL);
INSERT INTO e2e_orders VALUES (1, 'North', 'Lamp', 3, 30.50), (2, 'North', 'Chair', 2, 120.00), (3, 'South', 'Lamp', 5, 51.25),
  (4, 'South', 'Table', 1, 300.00), (5, 'West', 'Chair', 4, 240.00), (6, 'West', 'Lamp', 2, 20.00);
SQL
  echo "export E2E_PG_HOST=localhost E2E_PG_PORT=$PORT E2E_PG_DB=e2e E2E_PG_USER=e2e E2E_PG_PASSWORD=$password"
}

down() {
  docker rm -f "$NAME" >/dev/null 2>&1 || true
}

case "${1:-}" in
  up) up ;;
  down) down ;;
  *) fail "usage: postgres.sh up | down" ;;
esac
