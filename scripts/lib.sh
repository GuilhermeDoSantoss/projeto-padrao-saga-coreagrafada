#!/usr/bin/env bash
# Shared helpers for the Saga Commerce scripts. Source it; do not execute it.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE_FILE="$REPO_ROOT/infrastructure/docker/compose.yaml"
ENV_FILE="$REPO_ROOT/.env"
RUN_DIR="$REPO_ROOT/.run"
SERVICES=(orders-service inventory-service payments-service)

declare -A SERVICE_PORT=([orders-service]=8081 [inventory-service]=8082 [payments-service]=8083)

info() { printf '\033[1;34m[info]\033[0m %s\n' "$*"; }
ok() { printf '\033[1;32m[ ok ]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[warn]\033[0m %s\n' "$*"; }
fail() { printf '\033[1;31m[fail]\033[0m %s\n' "$*" >&2; }
die() { fail "$*"; exit 1; }

require_env_file() {
    [[ -f "$ENV_FILE" ]] || die ".env not found. Run scripts/init-env.sh (or copy .env.example) first."
}

load_env() {
    require_env_file
    set -a
    # shellcheck disable=SC1090
    source "$ENV_FILE"
    set +a
}

compose() {
    docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" "$@"
}
