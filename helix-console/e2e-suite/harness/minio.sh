#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-978: a throwaway S3-compatible store (MinIO) for the cloud storage tests, in Docker.
#   eval "$(e2e-suite/harness/minio.sh up)"   starts it with bucket e2e holding sales/e2e-sales.csv, and prints the
#                                             E2E_S3_* variables to export
#   e2e-suite/harness/minio.sh down           stops and removes it
# The keys are made up for each start and only printed for the caller's environment; they are never written to a file.
# E2E_S3_PORT (8973) and E2E_S3_CONTAINER (helix-e2e-minio) pick the port and the container's name.
set -euo pipefail
PORT=${E2E_S3_PORT:-8973}
NAME=${E2E_S3_CONTAINER:-helix-e2e-minio}
IMAGE=${E2E_S3_IMAGE:-bitnamilegacy/minio:2025.7.23-debian-12-r5}
fail() { echo "minio.sh: $*" >&2; exit 1; }

up() {
  docker inspect "$NAME" >/dev/null 2>&1 && fail "container $NAME exists: run minio.sh down first"
  ! lsof -nP -iTCP:"$PORT" -sTCP:LISTEN >/dev/null 2>&1 || fail "port $PORT is in use"
  local key secret i
  key=e2e$(openssl rand -hex 6); secret=$(openssl rand -hex 16)
  docker run -d --name "$NAME" -p "127.0.0.1:$PORT:9000" -e MINIO_ROOT_USER="$key" -e MINIO_ROOT_PASSWORD="$secret" \
    -e MINIO_DEFAULT_BUCKETS=e2e "$IMAGE" >/dev/null
  for (( i = 0; i < 90; i++ )); do
    curl -fsS "http://127.0.0.1:$PORT/minio/health/ready" >/dev/null 2>&1 && break
    sleep 1
  done
  (( i < 90 )) || { docker logs --tail 40 "$NAME" >&2; fail "MinIO did not start"; }
  printf 'region,product,units,amount\nNorth,Lamp,3,30.50\nNorth,Chair,2,120.00\nSouth,Lamp,5,51.25\nSouth,Table,1,300.00\nWest,Chair,4,240.00\n' \
    | docker exec -i "$NAME" sh -c "cat > /tmp/e2e-sales.csv && mc alias set local http://127.0.0.1:9000 \"\$MINIO_ROOT_USER\" \"\$MINIO_ROOT_PASSWORD\" >/dev/null \
        && (mc mb --ignore-existing local/e2e >/dev/null) && mc cp /tmp/e2e-sales.csv local/e2e/sales/e2e-sales.csv >/dev/null"
  echo "export E2E_S3_ENDPOINT=http://localhost:$PORT E2E_S3_BUCKET=e2e E2E_S3_ACCESS_KEY=$key E2E_S3_SECRET_KEY=$secret"
}

down() {
  docker rm -f "$NAME" >/dev/null 2>&1 || true
}

case "${1:-}" in
  up) up ;;
  down) down ;;
  *) fail "usage: minio.sh up | down" ;;
esac
