#!/usr/bin/env bash
# Creates the two logically isolated MySQL databases that share one local instance (decision D3).
#   orders_db   -> owned by ORDERS_DB_USERNAME   (orders-service)
#   payments_db -> owned by PAYMENTS_DB_USERNAME (payments-service)
# Each user only has privileges on its own database. Schemas are created by Liquibase, not here.
# Executed once by the official mysql image on an empty data directory.
set -euo pipefail

require() {
    local name="$1" pattern="$2"
    local value="${!name:-}"
    if [[ -z "$value" ]]; then
        echo "[init] missing required variable: $name" >&2
        exit 1
    fi
    if [[ ! "$value" =~ $pattern ]]; then
        echo "[init] invalid characters in $name (allowed: $pattern)" >&2
        exit 1
    fi
}

require ORDERS_DB_USERNAME '^[A-Za-z0-9_]{1,32}$'
require PAYMENTS_DB_USERNAME '^[A-Za-z0-9_]{1,32}$'
require ORDERS_DB_PASSWORD '^[A-Za-z0-9_-]{8,128}$'
require PAYMENTS_DB_PASSWORD '^[A-Za-z0-9_-]{8,128}$'

if [[ "$ORDERS_DB_USERNAME" == "$PAYMENTS_DB_USERNAME" ]]; then
    echo "[init] orders and payments must use different database users" >&2
    exit 1
fi

export MYSQL_PWD="${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD is required}"
mysql --protocol=socket -uroot <<SQL
CREATE DATABASE IF NOT EXISTS orders_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS payments_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS '${ORDERS_DB_USERNAME}'@'%' IDENTIFIED BY '${ORDERS_DB_PASSWORD}';
CREATE USER IF NOT EXISTS '${PAYMENTS_DB_USERNAME}'@'%' IDENTIFIED BY '${PAYMENTS_DB_PASSWORD}';

-- Local development: the service user also runs Liquibase, so it needs DDL on its own schema only.
-- Production would split a migration user (DDL) from a runtime user (DML) — see ADR-015.
-- The privileges are listed (no ALL: no GRANT OPTION, EVENT, TRIGGER, routines, LOCK TABLES) and the
-- underscore is escaped: in a grant "_" is a wildcard, so orders_db.* would also match orders1db.
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, DROP, INDEX, REFERENCES
    ON \`orders\\_db\`.* TO '${ORDERS_DB_USERNAME}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, DROP, INDEX, REFERENCES
    ON \`payments\\_db\`.* TO '${PAYMENTS_DB_USERNAME}'@'%';
FLUSH PRIVILEGES;
SQL
echo "[init] orders_db and payments_db created with isolated users"
