#!/usr/bin/env bash
# Demonstration (Phase 5, docs/operations/dlt-runbook.md): an outage longer than the ~91 s retry budget parks the
# event in the dead-letter topic, nothing reprocesses it when the database returns, and the audited replay recovers
# it once. Runs against the local Compose stack with the services started (scripts/start-services.sh) and the
# ops-cli jar built. It freezes the PostgreSQL container for about two minutes.
#   scripts/demo-long-outage.sh
set -euo pipefail
source "$(dirname "$0")/lib.sh"
load_env

orders="http://localhost:${SERVICE_PORT[orders-service]}/api/v1/orders"
inventory="http://localhost:${SERVICE_PORT[inventory-service]}"
inventory_ready="$(management_url inventory-service /actuator/health/readiness)"
dlt="orders.created.inventory-service.dlt"
postgres="$(compose ps -q postgres)"
[[ -n "$postgres" ]] || die "the postgres container is not running (scripts/infra-up.sh)"

step() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
field() { grep -o "\"$1\":\"[^\"]*\"" | head -1 | cut -d'"' -f4; }
order_status() { curl -fsS "$orders/$1" | field status; }

step "1. a product with 5 units"
product="$(curl -fsS -X POST "$inventory/api/v1/products" -H 'Content-Type: application/json' \
    -d '{"name":"Demo long outage","unitPriceCents":4900,"initialQuantity":5}' | field productId)"
echo "product $product"

step "2. PostgreSQL (Inventory) frozen; an order is placed"
docker pause "$postgres" >/dev/null
trap 'docker unpause "$postgres" >/dev/null 2>&1 || true' EXIT
order="$(curl -fsS -X POST "$orders" -H 'Content-Type: application/json' -H "Idempotency-Key: demo-$(date +%s)" \
    -d "{\"customerId\":\"demo-customer-001\",\"productId\":\"$product\",\"quantity\":2,\"paymentType\":\"PIX\"}" \
    | field orderId)"
echo "order $order: $(order_status "$order")"

step "3. waiting for the Inventory consumer to give up (8 deliveries, ~91 s of backoff)"
started=$SECONDS
until grep -q "key=$order" <<<"$("$REPO_ROOT/scripts/ops-cli.sh" list "$dlt" 2>/dev/null)"; do
    (( SECONDS - started < 240 )) || die "the event did not reach $dlt within 240 s"
    sleep 5
done
echo "parked after $(( SECONDS - started )) s"
"$REPO_ROOT/scripts/ops-cli.sh" list "$dlt" | grep -A6 "key=$order"

step "4. PostgreSQL is back: nothing reprocesses the parked event by itself"
docker unpause "$postgres" >/dev/null
trap - EXIT
until curl -fsS "$inventory_ready" >/dev/null 2>&1; do sleep 1; done
sleep 10
echo "Inventory readiness: UP; order $order is still $(order_status "$order")"

step "5. audited replay with the readiness gate"
"$REPO_ROOT/scripts/ops-cli.sh" replay "$dlt" --operator "demo-operator" --reason "postgres is back" \
    --ready-url "$inventory_ready"

step "6. the saga completes"
for _ in $(seq 1 60); do
    [[ "$(order_status "$order")" == "CONFIRMED" ]] && break
    sleep 1
done
echo "order $order: $(order_status "$order")"
"$REPO_ROOT/scripts/ops-cli.sh" status "$dlt" | grep -E "audited|$order|CONSUMED" | tail -3

step "7. a second replay run publishes nothing"
"$REPO_ROOT/scripts/ops-cli.sh" replay "$dlt" --operator "demo-operator" --reason "again" \
    --ready-url "$inventory_ready" | tail -1
