#!/usr/bin/env bash
# Phase 1 smoke test against the running Docker Compose stack.
#   - containers healthy
#   - MySQL: both databases exist and each service user is isolated from the other database (D3)
#   - PostgreSQL: inventory_db owned by the non-superuser service role
#   - with --with-services: health/readiness of the three services, Liquibase changesets applied,
#     and the seven saga topics provisioned with 3 partitions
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
fi

if [[ $failures -gt 0 ]]; then
    fail "$failures smoke check(s) failed"
    exit 1
fi
ok "all smoke checks passed"
