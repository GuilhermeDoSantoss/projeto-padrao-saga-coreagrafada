#!/usr/bin/env bash
# Shared helpers for the Saga Commerce scripts. Source it; do not execute it.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE_FILE="$REPO_ROOT/infrastructure/docker/compose.yaml"
ENV_FILE="$REPO_ROOT/.env"
RUN_DIR="$REPO_ROOT/.run"
SERVICES=(orders-service inventory-service payments-service)

declare -A SERVICE_PORT=([orders-service]=8081 [inventory-service]=8082 [payments-service]=8083)
# Actuator (health, info, prometheus) answers only on these ports, never on the API ports (PEND-F6-03).
declare -A MANAGEMENT_PORT=([orders-service]=9081 [inventory-service]=9082 [payments-service]=9083)

# Address of the services' management servers. The Prometheus container reaches the host as host.docker.internal
# (host-gateway): on Linux that is the Docker bridge gateway, so the management server listens there, reachable from
# local containers and not from the network. Elsewhere (Docker Desktop forwards to the host's loopback) 127.0.0.1.
# Override with MANAGEMENT_ADDRESS.
management_address() {
    if [[ -n "${MANAGEMENT_ADDRESS:-}" ]]; then
        echo "$MANAGEMENT_ADDRESS"
        return
    fi
    local gateway=""
    if [[ "$(uname -s)" == Linux ]] && command -v docker >/dev/null 2>&1; then
        gateway="$(docker network inspect bridge --format '{{(index .IPAM.Config 0).Gateway}}' 2>/dev/null || true)"
    fi
    echo "${gateway:-127.0.0.1}"
}

# management_url <service> <path>: e.g. management_url inventory-service /actuator/health/readiness
management_url() {
    echo "http://$(management_address):${MANAGEMENT_PORT[$1]}$2"
}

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
