#!/usr/bin/env bash
# Creates inventory_db owned by a non-superuser role (least privilege, ADR-015).
# The image's POSTGRES_USER stays as the admin superuser and is never used by the service.
# Executed once by the official postgres image on an empty data directory.
set -euo pipefail

: "${INVENTORY_DB_USERNAME:?INVENTORY_DB_USERNAME is required}"
: "${INVENTORY_DB_PASSWORD:?INVENTORY_DB_PASSWORD is required}"
if [[ ! "$INVENTORY_DB_USERNAME" =~ ^[a-z0-9_]{1,32}$ ]]; then
    echo "[init] invalid INVENTORY_DB_USERNAME (allowed: lowercase letters, digits, '_')" >&2
    exit 1
fi
if [[ ! "$INVENTORY_DB_PASSWORD" =~ ^[A-Za-z0-9_-]{8,128}$ ]]; then
    echo "[init] invalid characters in INVENTORY_DB_PASSWORD" >&2
    exit 1
fi

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -v app_user="$INVENTORY_DB_USERNAME" -v app_password="$INVENTORY_DB_PASSWORD" <<'SQL'
CREATE ROLE :"app_user" LOGIN PASSWORD :'app_password' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE DATABASE inventory_db OWNER :"app_user" ENCODING 'UTF8';
REVOKE ALL ON DATABASE inventory_db FROM PUBLIC;
SQL
echo "[init] inventory_db created and owned by $INVENTORY_DB_USERNAME"
