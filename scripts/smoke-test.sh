#!/usr/bin/env bash
# Smoke test against the running Docker Compose stack.
#   - containers healthy
#   - MySQL: both databases exist and each service user is isolated from the other database (D3)
#   - PostgreSQL: inventory_db owned by the non-superuser service role
#   - with --with-services: health/readiness of the three services, Liquibase changesets applied,
#     the seven saga topics provisioned with 3 partitions, and (Phase 2) the Orders flow:
#     POST -> 201 PENDING, idempotent replay, 409 on key reuse, GET, outbox SENT, orders.created on Kafka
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
    body="$(curl -fsS "http://localhost:$1/actuator/health")"
    for component in db kafkaBroker kafkaTopics; do
        grep -q "\"$component\":{\"status\":\"UP\"}" <<<"$body" || return 1
    done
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

# post_order <idempotency-key> <quantity>: writes headers/body to $SMOKE_TMP and prints the HTTP status
post_order() {
    curl -sS -o "$SMOKE_TMP/body" -D "$SMOKE_TMP/headers" -w '%{http_code}' -X POST "$ORDERS_URL" \
        -H 'Content-Type: application/json' -H "Idempotency-Key: $1" \
        -d "{\"customerId\":\"smoke-customer\",\"productId\":\"$SMOKE_PRODUCT\",\"quantity\":$2,\"paymentType\":\"PIX\"}"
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

order_is_readable() {
    curl -fsS "$ORDERS_URL/$SMOKE_ORDER_ID" | grep -q '"status":"PENDING"'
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
    compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:19092 \
        --topic orders.created --from-beginning --timeout-ms 15000 --property print.key=true 2>/dev/null \
        | grep -q "^$SMOKE_ORDER_ID"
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

if [[ "${1:-}" == "--with-services" ]]; then
    info "services"
    for service in "${SERVICES[@]}"; do
        port="${SERVICE_PORT[$service]}"
        check "$service readiness is UP" curl -fsS "http://localhost:$port/actuator/health/readiness"
        check "$service liveness is UP" curl -fsS "http://localhost:$port/actuator/health/liveness"
        check "$service components db, kafkaBroker, kafkaTopics are UP" health_components_up "$port"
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
fi

if [[ $failures -gt 0 ]]; then
    fail "$failures smoke check(s) failed"
    exit 1
fi
ok "all smoke checks passed"
