#!/usr/bin/env bash
# Operator tool for the dead-letter topics (ADR-017, docs/operations/dlt-runbook.md).
# Runs the ops-cli jar built by ./mvnw package against the local stack's Kafka.
#   scripts/ops-cli.sh inventory
#   scripts/ops-cli.sh list orders.created.inventory-service.dlt
#   scripts/ops-cli.sh replay orders.created.inventory-service.dlt --operator "$USER" --reason "postgres back" \
#       --ready-url "$(management_url inventory-service /actuator/health/readiness)" [--dry-run]
#   (the readiness URL is on the management port: 9082 on the address from management_address in scripts/lib.sh)
#   scripts/ops-cli.sh status orders.created.inventory-service.dlt
#   scripts/ops-cli.sh resolve orders.created.inventory-service.dlt --operator "$USER" --reason "relay crashed"
set -euo pipefail
source "$(dirname "$0")/lib.sh"
load_env

jar="$(find "$REPO_ROOT/ops-cli/target" -maxdepth 1 -name 'ops-cli-*-exec.jar' 2>/dev/null | head -1 || true)"
[[ -n "$jar" ]] || die "ops-cli jar not found; run ./mvnw -pl ops-cli -am -DskipTests package first"
for arg in "$@"; do
  # an explicit --bootstrap wins over the one from .env
  [[ "$arg" == "--bootstrap" ]] && exec java -jar "$jar" "$@"
done
exec java -jar "$jar" --bootstrap "${KAFKA_BOOTSTRAP_SERVERS:-localhost:9092}" "$@"
