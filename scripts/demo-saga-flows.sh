#!/usr/bin/env bash
# Demonstrates the three saga outcomes against the running stack (scripts/start-services.sh, profile demo):
#   A  approved           -> order CONFIRMED, reservation CONFIRMED, payment AUTHORIZED
#   B  insufficient stock -> order CANCELLED (INSUFFICIENT_STOCK), reservation REJECTED, no payment
#   C  payment denied     -> order CANCELLED (PAYMENT_DENIED), reservation RELEASED, payment DENIED
# Each order is placed over HTTP and followed until the saga ends; the stock balances are printed before and after,
# so the compensation of C is visible. Exits non-zero if any outcome differs from the expected one. Needs curl and jq.
#   scripts/demo-saga-flows.sh
set -euo pipefail
source "$(dirname "$0")/lib.sh"
command -v jq >/dev/null || die "jq is required"

ORDERS="http://localhost:${SERVICE_PORT[orders-service]}"
INVENTORY="http://localhost:${SERVICE_PORT[inventory-service]}"
PAYMENTS="http://localhost:${SERVICE_PORT[payments-service]}"
run="demo-$(date +%s)"

create_product() { # name, price in cents, initial quantity -> productId
    curl -fsS -X POST "$INVENTORY/api/v1/products" -H 'Content-Type: application/json' \
        -d "{\"name\":\"$1\",\"unitPriceCents\":$2,\"initialQuantity\":$3}" | jq -r .productId
}

place_order() { # customerId, productId, quantity -> orderId
    curl -fsS -X POST "$ORDERS/api/v1/orders" -H 'Content-Type: application/json' \
        -H "Idempotency-Key: $run-$1-$3" \
        -d "{\"customerId\":\"$1\",\"productId\":\"$2\",\"quantity\":$3,\"paymentType\":\"PIX\"}" | jq -r .orderId
}

wait_final() { # orderId -> final status (CONFIRMED or CANCELLED), at most 60 s
    local status=""
    for _ in $(seq 1 60); do
        status="$(curl -fsS "$ORDERS/api/v1/orders/$1" | jq -r .status)"
        [[ "$status" == CONFIRMED || "$status" == CANCELLED ]] && break
        sleep 1
    done
    echo "$status"
}

stock() { curl -fsS "$INVENTORY/api/v1/products/$1/stock" | jq -c '{available, reserved, sold}'; }

status_of() { # url -> the resource's "status", or "none" when it does not exist (404 Problem Details)
    local body code
    body="$(curl -sS -w '\n%{http_code}' "$1")"
    code="${body##*$'\n'}"
    if [[ "$code" == 200 ]]; then jq -r .status <<<"${body%$'\n'*}"; else echo none; fi
}
reservation() { status_of "$INVENTORY/api/v1/stock-reservations?orderId=$1"; }
payment() { status_of "$PAYMENTS/api/v1/payments?orderId=$1"; }

status=0
show() { # label, orderId, expected order, expected reservation, expected payment
    local order res pay
    order="$(wait_final "$2")"
    sleep 2 # the reservation confirmation (A) follows orders.confirmed
    res="$(reservation "$2")"
    pay="$(payment "$2")"
    if [[ "$order" == "$3" && "$res" == "$4" && "$pay" == "$5" ]]; then
        ok "$1: order $order, reservation $res, payment $pay"
    else
        fail "$1: order $order, reservation $res, payment $pay (expected $3, $4, $5)"
        status=1
    fi
    info "    order $2 → $ORDERS/api/v1/orders/$2"
}

product="$(create_product "Teclado mecânico $run" 12990 3)"
info "product $product, stock before: $(stock "$product")"

order_a="$(place_order demo-customer-001 "$product" 1)"
show "A approved" "$order_a" CONFIRMED CONFIRMED AUTHORIZED

order_b="$(place_order demo-customer-002 "$product" 5)"
show "B insufficient stock" "$order_b" CANCELLED REJECTED none

order_c="$(place_order sim-decline-demo-003 "$product" 1)"
show "C payment denied" "$order_c" CANCELLED RELEASED DENIED

info "stock after: $(stock "$product") (A sold 1; B never reserved; C reserved 1 and released it)"
exit $status
