#!/usr/bin/env bash
# Captures the real data shown in the presentation video, from the running local stack
# (scripts/infra-up.sh core observability; SPRING_PROFILES_ACTIVE=demo,observability scripts/start-services.sh).
# It places the three orders of the demonstration against a "Teclado mecânico TKL", follows each one until the saga
# ends and stores, in data/: the HTTP requests and responses, the observed status timeline, the stock balances, the
# outbox rows and inbox entries of the approved order, the Kafka events of its saga (read back from the topics) and
# the trace id used for the Jaeger, Loki and Grafana captures (capture-screens.mjs). Needs curl and jq.
#   docs/presentation/video/capture-evidence.sh
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
source "$HERE/../../../scripts/lib.sh"
load_env
command -v jq >/dev/null || die "jq is required"

ORDERS="http://localhost:${SERVICE_PORT[orders-service]}"
INVENTORY="http://localhost:${SERVICE_PORT[inventory-service]}"
PAYMENTS="http://localhost:${SERVICE_PORT[payments-service]}"
OUT="$HERE/data"
mkdir -p "$OUT"
run="video-$(date +%s)"
now_ms() { date +%s%3N; }

stock() { curl -fsS "$INVENTORY/api/v1/products/$1/stock" | jq -c '{available, reserved, sold}'; }

order_request() { # customerId productId quantity -> request body
    jq -nc --arg c "$1" --arg p "$2" --argjson q "$3" '{customerId: $c, productId: $p, quantity: $q, paymentType: "PIX"}'
}

follow() { # label orderId productId t0 -> data/<label>-timeline.json: distinct order statuses and stock balances seen
    local label="$1" order="$2" product="$3" t0="$4" last="" status balance lastb="" events="[]"
    for _ in $(seq 1 600); do
        status="$(curl -fsS "$ORDERS/api/v1/orders/$order" | jq -r .status)"
        balance="$(stock "$product")"
        if [[ "$status" != "$last" || "$balance" != "$lastb" ]]; then
            events="$(jq -c --arg s "$status" --argjson b "$balance" --argjson t "$(($(now_ms) - t0))" \
                '. + [{ms: $t, status: $s, stock: $b}]' <<<"$events")"
            last="$status"
            lastb="$balance"
        fi
        [[ "$status" == CONFIRMED || "$status" == CANCELLED ]] && break
        sleep 0.05
    done
    sleep 2 # the reservation confirmation (A) follows orders.confirmed
    events="$(jq -c --arg s "$status" --argjson b "$(stock "$product")" --argjson t "$(($(now_ms) - t0))" \
        '. + [{ms: $t, status: $s, stock: $b, settled: true}]' <<<"$events")"
    echo "$events" | jq . >"$OUT/$label-timeline.json"
}

resource() { # url -> body, or {"status":"none"} when it does not exist
    local body code
    body="$(curl -sS -w '\n%{http_code}' "$1")"
    code="${body##*$'\n'}"
    if [[ "$code" == 200 ]]; then echo "${body%$'\n'*}"; else echo '{"status":"none"}'; fi
}

place() { # label customerId productId quantity
    local body response t0 order
    body="$(order_request "$2" "$3" "$4")"
    t0="$(now_ms)"
    response="$(curl -fsS -X POST "$ORDERS/api/v1/orders" -H 'Content-Type: application/json' \
        -H "Idempotency-Key: $run-$1" -d "$body")"
    order="$(jq -r .orderId <<<"$response")"
    jq -n --argjson req "$body" --argjson res "$response" --arg key "$run-$1" \
        '{method: "POST", path: "/api/v1/orders", idempotencyKey: $key, request: $req, response: $res}' >"$OUT/$1-post.json"
    follow "$1" "$order" "$3" "$t0"
    resource "$ORDERS/api/v1/orders/$order" | jq . >"$OUT/$1-order.json"
    resource "$INVENTORY/api/v1/stock-reservations?orderId=$order" | jq . >"$OUT/$1-reservation.json"
    resource "$PAYMENTS/api/v1/payments?orderId=$order" | jq . >"$OUT/$1-payment.json"
    info "$1: order $order → $(jq -r .status "$OUT/$1-order.json"), reservation $(jq -r .status "$OUT/$1-reservation.json"), payment $(jq -r .status "$OUT/$1-payment.json")"
    echo "$order"
}

info "product"
product_body='{"name":"Teclado mecânico TKL","unitPriceCents":34990,"initialQuantity":3}'
product_response="$(curl -fsS -X POST "$INVENTORY/api/v1/products" -H 'Content-Type: application/json' -d "$product_body")"
product="$(jq -r .productId <<<"$product_response")"
jq -n --argjson req "$product_body" --argjson res "$product_response" --argjson stock "$(stock "$product")" \
    '{method: "POST", path: "/api/v1/products", request: $req, response: $res, stockBefore: $stock}' >"$OUT/product.json"

order_a="$(place a cliente-demo-001 "$product" 1 | tail -1)"
order_b="$(place b cliente-demo-002 "$product" 5 | tail -1)"
order_c="$(place c sim-decline-cliente-003 "$product" 1 | tail -1)"
stock "$product" | jq . >"$OUT/stock-after.json"

info "outbox and inbox rows of order A"
mysql_orders() {
    compose exec -T -e MYSQL_PWD="$ORDERS_DB_PASSWORD" mysql mysql -h 127.0.0.1 -u"$ORDERS_DB_USERNAME" -B orders_db -e "$1"
}
mysql_orders "SELECT event_type, topic, status, attempts, DATE_FORMAT(created_at, '%H:%i:%s.%f') AS created_at,
    DATE_FORMAT(published_at, '%H:%i:%s.%f') AS published_at FROM outbox_events
    WHERE message_key = '$order_a' ORDER BY created_at" >"$OUT/a-orders-outbox.tsv"
mysql_orders "SELECT consumer_name, event_type, outcome FROM processed_messages
    WHERE order_id = UUID_TO_BIN('$order_a') ORDER BY processed_at" >"$OUT/a-orders-inbox.tsv"
traceparent="$(mysql_orders "SELECT traceparent FROM outbox_events WHERE message_key = '$order_a'
    AND event_type = 'orders.created'" | tail -1)"
trace_a="$(cut -d- -f2 <<<"$traceparent")"
trace_c="$(mysql_orders "SELECT traceparent FROM outbox_events WHERE message_key = '$order_c'
    AND event_type = 'orders.created'" | tail -1 | cut -d- -f2)"
compose exec -T -e PGPASSWORD="$INVENTORY_DB_PASSWORD" postgres psql -h 127.0.0.1 -U "$INVENTORY_DB_USERNAME" \
    -d inventory_db -A -F $'\t' -c "SELECT consumer_name, event_type, outcome FROM processed_messages
    WHERE order_id = '$order_a' ORDER BY processed_at" | sed '$d' >"$OUT/a-inventory-inbox.tsv"

info "Kafka events of order A"
: >"$OUT/a-kafka-events.jsonl"
for topic in orders.created inventory.reserved payments.authorized orders.confirmed; do
    compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:19092 --topic "$topic" \
        --from-beginning --timeout-ms 8000 --property print.key=true --property key.separator=$'\t' 2>/dev/null |
        awk -F'\t' -v k="$order_a" '$1 == k { print $2 }' | jq -c --arg t "$topic" '{topic: $t, envelope: .}' \
        >>"$OUT/a-kafka-events.jsonl" || true
done

jq -n --arg product "$product" --arg a "$order_a" --arg b "$order_b" --arg c "$order_c" --arg trace "$trace_a" --arg traceC "$trace_c" \
    --arg at "$(date -u +%FT%TZ)" --arg sha "$(git -C "$HERE" rev-parse --short HEAD)" \
    '{capturedAt: $at, commit: $sha, productId: $product, orders: {a: $a, b: $b, c: $c}, traceA: $trace, traceC: $traceC}' >"$OUT/run.json"
ok "evidence in $OUT (trace A $trace_a)"
