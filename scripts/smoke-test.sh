#!/usr/bin/env bash
# Smoke test against the running Docker Compose stack.
#   - containers healthy
#   - MySQL: both databases exist and each service user is isolated from the other database (D3)
#   - PostgreSQL: inventory_db owned by the non-superuser service role
#   - with --with-services: health/readiness of the three services, Liquibase changesets applied,
#     the seven saga topics provisioned with 3 partitions, and (Phase 2) the Orders flow:
#     POST -> 201 PENDING, idempotent replay, 409 on key reuse, GET, outbox SENT, orders.created on Kafka,
#     and (Phase 3) the Inventory flow: catalog, idempotent stock adjustment, orders.created consumed from Kafka,
#     RESERVED / REJECTED decisions, balances, inventory.* events on Kafka and the three dead-letter topics,
#     and (Phase 4) the whole saga: flow A (payment authorized, order CONFIRMED, units sold), flow B (insufficient
#     stock, order CANCELLED, no payment) and flow C (payment denied, stock released once, order CANCELLED)
# Exit code is non-zero if any check fails.
set -uo pipefail
source "$(dirname "$0")/lib.sh"
load_env

failures=0

check() {
    local description="$1"
    shift
    if "$@" >/dev/null 2>&1; then
        ok "$description"
    else
        fail "$description"
        failures=$((failures + 1))
    fi
}

check_denied() {
    local description="$1"
    shift
    if "$@" >/dev/null 2>&1; then
        fail "$description (access was granted)"
        failures=$((failures + 1))
    else
        ok "$description"
    fi
}

mysql_as() {
    local user="$1" password="$2" database="$3" sql="$4"
    compose exec -T -e MYSQL_PWD="$password" mysql mysql -h 127.0.0.1 -u"$user" -N -B "$database" -e "$sql"
}

psql_admin() {
    local database="$1" sql="$2"
    compose exec -T postgres psql -U postgres -d "$database" -tAc "$sql"
}

container_healthy() {
    [[ "$(compose ps --format '{{.Health}}' "$1")" == "healthy" ]]
}

inventory_db_owned_by_service_role() {
    local owner
    owner="$(psql_admin postgres "SELECT pg_get_userbyid(d.datdba) || ':' || r.rolsuper
        FROM pg_database d JOIN pg_roles r ON r.oid = d.datdba WHERE d.datname = 'inventory_db'")"
    [[ "$owner" == "$INVENTORY_DB_USERNAME:false" ]]
}

health_components_up() {
    local body
    body="$(curl -fsS "$(management_url "$1" /actuator/health)")"
    for component in db kafkaBroker kafkaTopics; do
        grep -q "\"$component\":{\"status\":\"UP\"}" <<<"$body" || return 1
    done
}

# PEND-F6-03: actuator answers only on the management port; the API port knows nothing about it
actuator_not_on_api_port() {
    [[ "$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:${SERVICE_PORT[$1]}/actuator/health")" == "404" ]]
}

# ADR-015: the API listens on loopback only. Checked by behaviour, with curl only (no ss/netstat, absent on many
# machines): the API answers on 127.0.0.1 and refuses a connection on another address of this host (on Linux the
# Docker bridge gateway, where the management port does answer).
api_listens_on_loopback_only() {
    local port="${SERVICE_PORT[$1]}" other="$2" code
    code="$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$port/actuator/health")"
    [[ "$code" != "000" ]] || return 1
    curl -s -o /dev/null -m 3 "http://$other:$port/" && return 1
    [[ $? -eq 7 ]] # 7 = connection refused: nothing listens on that address
}

mysql_changesets_applied() {
    [[ "$(mysql_as "$1" "$2" "$3" 'SELECT COUNT(*) FROM DATABASECHANGELOG')" -ge 2 ]]
}

postgres_changesets_applied() {
    [[ "$(psql_admin inventory_db 'SELECT COUNT(*) FROM databasechangelog')" -ge 2 ]]
}

ORDERS_URL="http://localhost:${SERVICE_PORT[orders-service]:-8081}/api/v1/orders"
SMOKE_TMP="$(mktemp -d)"
trap 'rm -rf "$SMOKE_TMP"' EXIT
SMOKE_KEY="smoke-$(date +%s)-$RANDOM"
SMOKE_PRODUCT="0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33"
SMOKE_ORDER_ID=""

# post_order <idempotency-key> <quantity> [product-id] [payment-type]: writes headers/body to $SMOKE_TMP,
# prints the HTTP status
post_order() {
    curl -sS -o "$SMOKE_TMP/body" -D "$SMOKE_TMP/headers" -w '%{http_code}' -X POST "$ORDERS_URL" \
        -H 'Content-Type: application/json' -H "Idempotency-Key: $1" \
        -d "{\"customerId\":\"smoke-customer\",\"productId\":\"${3:-$SMOKE_PRODUCT}\",\"quantity\":$2,\"paymentType\":\"${4:-PIX}\"}"
}

json_field() {
    grep -o "\"$1\":\"[^\"]*\"" "$SMOKE_TMP/body" | head -1 | cut -d'"' -f4
}

orders_phase2_changesets() {
    [[ "$(mysql_as "$ORDERS_DB_USERNAME" "$ORDERS_DB_PASSWORD" orders_db \
        "SELECT COUNT(*) FROM DATABASECHANGELOG WHERE id IN ('orders-0003-create-orders',
         'orders-0004-create-order-idempotency-keys')")" == "2" ]]
}

order_is_accepted() {
    [[ "$(post_order "$SMOKE_KEY" 1)" == "201" ]] || return 1
    grep -qi '^location: /api/v1/orders/' "$SMOKE_TMP/headers" || return 1
    [[ "$(json_field status)" == "PENDING" ]] || return 1
    SMOKE_ORDER_ID="$(json_field orderId)"
    [[ -n "$SMOKE_ORDER_ID" ]]
}

order_replay_is_idempotent() {
    [[ "$(post_order "$SMOKE_KEY" 1)" == "201" ]] || return 1
    grep -qi '^idempotent-replayed: true' "$SMOKE_TMP/headers" || return 1
    [[ "$(json_field orderId)" == "$SMOKE_ORDER_ID" ]]
}

order_key_reuse_conflicts() {
    [[ "$(post_order "$SMOKE_KEY" 2)" == "409" ]] && grep -q '"code":"IDEMPOTENCY_KEY_REUSED"' "$SMOKE_TMP/body"
}

# The body is captured first: with pipefail, `curl | grep -q` fails whenever grep exits before curl finishes
# writing (SIGPIPE), even on a match (shellcheck SC2337).
order_is_readable() {
    local body
    body="$(curl -fsS "$ORDERS_URL/$SMOKE_ORDER_ID")" || return 1
    grep -q "\"orderId\":\"$SMOKE_ORDER_ID\"" <<<"$body"
}

order_outbox_sent() {
    local status
    for _ in $(seq 1 20); do
        status="$(mysql_as "$ORDERS_DB_USERNAME" "$ORDERS_DB_PASSWORD" orders_db \
            "SELECT status FROM outbox_events WHERE message_key = '$SMOKE_ORDER_ID'")"
        [[ "$status" == "SENT" ]] && return 0
        sleep 1
    done
    return 1
}

orders_created_on_kafka() {
    on_kafka orders.created "$SMOKE_ORDER_ID"
}

INVENTORY_URL="http://localhost:${SERVICE_PORT[inventory-service]:-8082}/api/v1"
SMOKE_INVENTORY_PRODUCT=""
SMOKE_RESERVED_ORDER=""
SMOKE_SHORT_ORDER=""

json_number() {
    grep -o "\"$1\":[0-9-]*" "$SMOKE_TMP/body" | head -1 | cut -d: -f2
}

inventory_phase3_changesets() {
    [[ "$(psql_admin inventory_db "SELECT COUNT(*) FROM databasechangelog WHERE id IN (
        'inventory-0003-create-products', 'inventory-0004-create-stock-levels',
        'inventory-0005-create-stock-reservations', 'inventory-0006-create-stock-adjustments')")" == "4" ]]
}

product_is_created() {
    local status
    status="$(curl -sS -o "$SMOKE_TMP/body" -D "$SMOKE_TMP/headers" -w '%{http_code}' -X POST \
        "$INVENTORY_URL/products" -H 'Content-Type: application/json' \
        -d '{"name":"Smoke keyboard","unitPriceCents":12990,"initialQuantity":2}')"
    [[ "$status" == "201" ]] || return 1
    grep -qi '^location: /api/v1/products/' "$SMOKE_TMP/headers" || return 1
    SMOKE_INVENTORY_PRODUCT="$(json_field productId)"
    [[ -n "$SMOKE_INVENTORY_PRODUCT" ]]
}

# adjust <idempotency-key> <delta>: prints the HTTP status
adjust() {
    curl -sS -o "$SMOKE_TMP/body" -D "$SMOKE_TMP/headers" -w '%{http_code}' -X POST \
        "$INVENTORY_URL/products/$SMOKE_INVENTORY_PRODUCT/stock/adjustments" -H 'Content-Type: application/json' \
        -H "Idempotency-Key: $1" -d "{\"delta\":$2,\"reason\":\"smoke restock\"}"
}

adjustment_is_idempotent() {
    local key
    key="smoke-adjust-$(date +%s)-$RANDOM"
    [[ "$(adjust "$key" 1)" == "201" ]] && [[ "$(json_number available)" == "3" ]] || return 1
    [[ "$(adjust "$key" 1)" == "201" ]] && grep -qi '^idempotent-replayed: true' "$SMOKE_TMP/headers" || return 1
    [[ "$(json_number available)" == "3" ]] || return 1
    [[ "$(adjust "$key" 2)" == "409" ]] && grep -q '"code":"IDEMPOTENCY_KEY_REUSED"' "$SMOKE_TMP/body"
}

removal_beyond_available_conflicts() {
    [[ "$(adjust "smoke-remove-$(date +%s)-$RANDOM" -99)" == "409" ]] \
        && grep -q '"code":"INSUFFICIENT_AVAILABLE_STOCK"' "$SMOKE_TMP/body"
}

# reservation_is <order-id> <status-regex> [rejection-reason]: polls the Inventory decision of an order
reservation_is() {
    local body
    for _ in $(seq 1 30); do
        body="$(curl -fsS "$INVENTORY_URL/stock-reservations?orderId=$1" 2>/dev/null)"
        if grep -Eq "\"status\":\"($2)\"" <<<"$body"; then
            [[ -z "${3:-}" ]] || grep -q "\"rejectionReason\":\"$3\"" <<<"$body"
            return
        fi
        sleep 1
    done
    return 1
}

# stock_is <available> <reserved> <sold> [product-id]: polls, since the saga keeps moving the balances
stock_is() {
    local body
    for _ in $(seq 1 30); do
        body="$(curl -fsS "$INVENTORY_URL/products/${4:-$SMOKE_INVENTORY_PRODUCT}/stock" 2>/dev/null)" || body=""
        grep -q "\"available\":$1,\"reserved\":$2,\"sold\":$3" <<<"$body" && return 0
        sleep 1
    done
    return 1
}

# place_order_for <label> <quantity> [product-id] [payment-type]: prints the order id
place_order_for() {
    [[ "$(post_order "smoke-$1-$(date +%s)-$RANDOM" "$2" "${3:-$SMOKE_INVENTORY_PRODUCT}" "${4:-PIX}")" == "201" ]] \
        || return 1
    json_field orderId
}

PAYMENTS_URL="http://localhost:${SERVICE_PORT[payments-service]:-8083}/api/v1/payments"
SMOKE_DENIED_PRODUCT=""
SMOKE_DENIED_ORDER=""

# order_is <order-id> <status> [cancellation-reason]: polls the customer-facing state of the order
order_is() {
    local body
    for _ in $(seq 1 60); do
        body="$(curl -fsS "$ORDERS_URL/$1" 2>/dev/null)"
        if grep -q "\"status\":\"$2\"" <<<"$body"; then
            [[ -z "${3:-}" ]] || grep -q "\"cancellationReason\":\"$3\"" <<<"$body"
            return
        fi
        sleep 1
    done
    return 1
}

# payment_is <order-id> <status> [denial-reason]
payment_is() {
    local body
    for _ in $(seq 1 60); do
        body="$(curl -fsS "$PAYMENTS_URL?orderId=$1" 2>/dev/null)"
        if grep -q "\"status\":\"$2\"" <<<"$body"; then
            [[ -z "${3:-}" ]] || grep -q "\"denialReason\":\"$3\"" <<<"$body"
            return
        fi
        sleep 1
    done
    return 1
}

no_payment_for() {
    [[ "$(curl -sS -o /dev/null -w '%{http_code}' "$PAYMENTS_URL?orderId=$1")" == "404" ]]
}

payments_phase4_changesets() {
    [[ "$(mysql_as "$PAYMENTS_DB_USERNAME" "$PAYMENTS_DB_PASSWORD" payments_db \
        "SELECT COUNT(*) FROM DATABASECHANGELOG WHERE id IN ('payments-0003-create-payments',
         'payments-0004-create-payment-attempts', 'payments-0005-create-simulated-provider')")" == "3" ]]
}

phase5_changesets() {
    [[ "$(mysql_as "$ORDERS_DB_USERNAME" "$ORDERS_DB_PASSWORD" orders_db \
        "SELECT COUNT(*) FROM DATABASECHANGELOG WHERE id = 'orders-0006-add-reliability-indexes'")" == "1" ]] &&
    [[ "$(mysql_as "$PAYMENTS_DB_USERNAME" "$PAYMENTS_DB_PASSWORD" payments_db \
        "SELECT COUNT(*) FROM DATABASECHANGELOG WHERE id = 'payments-0006-add-outbox-purge-index'")" == "1" ]] &&
    [[ "$(psql_admin inventory_db \
        "SELECT COUNT(*) FROM databasechangelog WHERE id = 'inventory-0007-add-outbox-purge-index'")" == "1" ]]
}

# Records retained in the saga's dead-letter topics, through the operator tool ("" if it cannot list 8 of them).
# A dead-letter topic is append-only (14 days): records already replayed stay there, so the check compares totals.
dlt_total() {
    local listing
    listing="$("$REPO_ROOT/scripts/ops-cli.sh" inventory 2>/dev/null)" || return 0
    [[ "$(grep -c '\.dlt ' <<<"$listing")" == "8" ]] || return 0
    grep '\.dlt ' <<<"$listing" | awk '{ s += $2 } END { print s + 0 }'
}

# ops-cli sees the 8 dead-letter topics and none of the smoke's flows parked anything.
no_record_parked_during_the_smoke() {
    local now
    now="$(dlt_total)"
    [[ -n "$SMOKE_DLT_BASELINE" && "$now" == "$SMOKE_DLT_BASELINE" ]]
}

denied_product_is_created() {
    [[ "$(curl -sS -o "$SMOKE_TMP/body" -w '%{http_code}' -X POST "$INVENTORY_URL/products" \
        -H 'Content-Type: application/json' \
        -d '{"name":"Smoke monitor","unitPriceCents":60000,"initialQuantity":3}')" == "201" ]] || return 1
    SMOKE_DENIED_PRODUCT="$(json_field productId)"
    [[ -n "$SMOKE_DENIED_PRODUCT" ]]
}

# on_kafka <topic> <key>: true if a record with this key is on the topic. The output is captured first: piping
# into "grep -q" would close the pipe early, the consumer would die on SIGPIPE and pipefail would report a failure.
on_kafka() {
    local records
    records="$(compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:19092 \
        --topic "$1" --from-beginning --timeout-ms 15000 --formatter-property print.key=true 2>/dev/null)"
    grep -q "^$2" <<<"$records"
}

inventory_outbox_sent() {
    local pending
    for _ in $(seq 1 20); do
        pending="$(psql_admin inventory_db "SELECT COUNT(*) FROM outbox_events
            WHERE message_key IN ('$SMOKE_RESERVED_ORDER', '$SMOKE_SHORT_ORDER') AND status <> 'SENT'")"
        [[ "$pending" == "0" ]] && return 0
        sleep 1
    done
    return 1
}

topic_has_partitions() {
    local description
    description="$(compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 \
        --describe --topic "$1")"
    grep -q "PartitionCount: $2" <<<"$description"
}

info "infrastructure"
for container in kafka mysql postgres; do
    check "$container container is healthy" container_healthy "$container"
done

info "database isolation"
check "orders user reaches orders_db" mysql_as "$ORDERS_DB_USERNAME" "$ORDERS_DB_PASSWORD" orders_db "SELECT 1"
check "payments user reaches payments_db" mysql_as "$PAYMENTS_DB_USERNAME" "$PAYMENTS_DB_PASSWORD" payments_db "SELECT 1"
check_denied "orders user is denied on payments_db" \
    mysql_as "$ORDERS_DB_USERNAME" "$ORDERS_DB_PASSWORD" payments_db "SELECT 1"
check_denied "payments user is denied on orders_db" \
    mysql_as "$PAYMENTS_DB_USERNAME" "$PAYMENTS_DB_PASSWORD" orders_db "SELECT 1"
check "inventory_db is owned by the non-superuser service role" inventory_db_owned_by_service_role

SMOKE_DLT_BASELINE=""
if [[ "${1:-}" == "--with-services" ]]; then
    SMOKE_DLT_BASELINE="$(dlt_total)"
    info "services"
    for service in "${SERVICES[@]}"; do
        check "$service readiness is UP (management port)" curl -fsS "$(management_url "$service" /actuator/health/readiness)"
        check "$service liveness is UP (management port)" curl -fsS "$(management_url "$service" /actuator/health/liveness)"
        check "$service components db, kafkaBroker, kafkaTopics are UP" health_components_up "$service"
        check "$service serves no actuator endpoint on its API port" actuator_not_on_api_port "$service"
        if [[ "$(management_address)" != 127.* ]]; then
            check "$service API listens on loopback only" api_listens_on_loopback_only "$service" "$(management_address)"
        else
            warn "$service API loopback check skipped: no non-loopback address of this host is known"
        fi
    done

    info "Liquibase"
    check "orders_db changesets applied" mysql_changesets_applied "$ORDERS_DB_USERNAME" "$ORDERS_DB_PASSWORD" orders_db
    check "payments_db changesets applied" \
        mysql_changesets_applied "$PAYMENTS_DB_USERNAME" "$PAYMENTS_DB_PASSWORD" payments_db
    check "inventory_db changesets applied" postgres_changesets_applied

    info "Kafka topics (7 saga topics, 3 partitions each)"
    for topic in orders.created orders.confirmed inventory.reserved inventory.insufficient-stock \
        inventory.released payments.authorized payments.denied; do
        check "topic $topic has 3 partitions" topic_has_partitions "$topic" 3
    done

    info "Orders flow (Phase 2)"
    check "orders_db has the Phase 2 changesets (orders, idempotency keys)" orders_phase2_changesets
    if order_is_accepted; then
        ok "POST /api/v1/orders returns 201 PENDING with Location ($SMOKE_ORDER_ID)"
        check "same Idempotency-Key and payload replays the same order" order_replay_is_idempotent
        check "same Idempotency-Key with another payload returns 409" order_key_reuse_conflicts
        check "GET /api/v1/orders/{id} returns the order" order_is_readable
        check "outbox row reaches SENT (relay acknowledged by the broker)" order_outbox_sent
        check "orders.created record with key = orderId is on Kafka" orders_created_on_kafka
    else
        fail "POST /api/v1/orders returns 201 PENDING with Location"
        failures=$((failures + 1))
    fi

    info "Inventory flow (Phase 3)"
    check "inventory_db has the Phase 3 changesets (catalog, balances, reservations, adjustments)" \
        inventory_phase3_changesets
    for dlt in orders.created.inventory-service.dlt orders.confirmed.inventory-service.dlt \
        payments.denied.inventory-service.dlt; do
        check "dead-letter topic $dlt has 1 partition" topic_has_partitions "$dlt" 1
    done
    if [[ -n "$SMOKE_ORDER_ID" ]]; then
        check "order for an unknown product is REJECTED (PRODUCT_NOT_FOUND) by Inventory" \
            reservation_is "$SMOKE_ORDER_ID" REJECTED PRODUCT_NOT_FOUND
        check "inventory.insufficient-stock record with key = orderId is on Kafka" \
            on_kafka inventory.insufficient-stock "$SMOKE_ORDER_ID"
    fi
    if product_is_created; then
        ok "POST /api/v1/products returns 201 with Location ($SMOKE_INVENTORY_PRODUCT)"
        check "stock adjustment is applied once per Idempotency-Key (replay, 409 on reuse)" adjustment_is_idempotent
        check "removal beyond the available balance returns 409" removal_beyond_available_conflicts
        SMOKE_RESERVED_ORDER="$(place_order_for reserve 2)"
        SMOKE_SHORT_ORDER="$(place_order_for short 5)"
        check "orders.created consumed: order of 2 units is reserved" \
            reservation_is "$SMOKE_RESERVED_ORDER" 'RESERVED|CONFIRMED'
        check "order of 5 units with 1 left is REJECTED (INSUFFICIENT_STOCK)" \
            reservation_is "$SMOKE_SHORT_ORDER" REJECTED INSUFFICIENT_STOCK
        check "inventory outbox rows reach SENT" inventory_outbox_sent
        check "inventory.reserved record with key = orderId is on Kafka" \
            on_kafka inventory.reserved "$SMOKE_RESERVED_ORDER"
    else
        fail "POST /api/v1/products returns 201 with Location"
        failures=$((failures + 1))
    fi

    info "Saga end to end (Phase 4)"
    check "payments_db has the Phase 4 changesets (payments, attempts, simulated provider)" payments_phase4_changesets
    for dlt in inventory.insufficient-stock.orders-service.dlt inventory.released.orders-service.dlt \
        payments.authorized.orders-service.dlt payments.denied.orders-service.dlt \
        inventory.reserved.payments-service.dlt; do
        check "dead-letter topic $dlt has 1 partition" topic_has_partitions "$dlt" 1
    done
    if [[ -n "$SMOKE_ORDER_ID" ]]; then
        check "unknown product: order CANCELLED (PRODUCT_UNAVAILABLE)" \
            order_is "$SMOKE_ORDER_ID" CANCELLED PRODUCT_UNAVAILABLE
    fi
    if [[ -n "$SMOKE_RESERVED_ORDER" ]]; then
        check "flow A: payment AUTHORIZED" payment_is "$SMOKE_RESERVED_ORDER" AUTHORIZED
        check "flow A: order CONFIRMED" order_is "$SMOKE_RESERVED_ORDER" CONFIRMED
        check "flow A: reservation CONFIRMED" reservation_is "$SMOKE_RESERVED_ORDER" CONFIRMED
        check "flow A: balances available=1 reserved=0 sold=2" stock_is 1 0 2
        check "flow A: payments.authorized on Kafka" on_kafka payments.authorized "$SMOKE_RESERVED_ORDER"
        check "flow A: orders.confirmed on Kafka" on_kafka orders.confirmed "$SMOKE_RESERVED_ORDER"
    fi
    if [[ -n "$SMOKE_SHORT_ORDER" ]]; then
        check "flow B: order CANCELLED (INSUFFICIENT_STOCK)" order_is "$SMOKE_SHORT_ORDER" CANCELLED INSUFFICIENT_STOCK
        check "flow B: no payment was created" no_payment_for "$SMOKE_SHORT_ORDER"
    fi
    if denied_product_is_created; then
        # CREDIT_CARD above R$ 1.000,00 is declined by the simulated provider's business rule
        SMOKE_DENIED_ORDER="$(place_order_for denied 2 "$SMOKE_DENIED_PRODUCT" CREDIT_CARD)"
        check "flow C: payment DENIED (AMOUNT_LIMIT_EXCEEDED)" \
            payment_is "$SMOKE_DENIED_ORDER" DENIED AMOUNT_LIMIT_EXCEEDED
        check "flow C: reservation RELEASED" reservation_is "$SMOKE_DENIED_ORDER" RELEASED
        check "flow C: order CANCELLED (PAYMENT_DENIED) after the release" \
            order_is "$SMOKE_DENIED_ORDER" CANCELLED PAYMENT_DENIED
        check "flow C: balances back to available=3 reserved=0 sold=0" stock_is 3 0 0 "$SMOKE_DENIED_PRODUCT"
        check "flow C: payments.denied on Kafka" on_kafka payments.denied "$SMOKE_DENIED_ORDER"
        check "flow C: inventory.released on Kafka" on_kafka inventory.released "$SMOKE_DENIED_ORDER"
    else
        fail "flow C: product for the denied payment created"
        failures=$((failures + 1))
    fi
fi

if [[ "${1:-}" == "--with-services" ]]; then
    info "Reliability (Phase 5)"
    check "the three databases have the Phase 5 changesets (outbox purge and reconciliation indexes)" phase5_changesets
    check "ops-cli sees the 8 dead-letter topics and flows A, B and C parked nothing" no_record_parked_during_the_smoke
fi

if [[ $failures -gt 0 ]]; then
    fail "$failures smoke check(s) failed"
    exit 1
fi
ok "all smoke checks passed"
