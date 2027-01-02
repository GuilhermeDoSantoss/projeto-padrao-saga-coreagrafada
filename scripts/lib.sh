#!/usr/bin/env bash
# Shared helpers for the Saga Commerce scripts. Source it; do not execute it.

# $0: zsh, where the README sources this file too, has no BASH_SOURCE. pwd -P: the same path through a symbolic link.
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")/.." && pwd -P)"
COMPOSE_FILE="$REPO_ROOT/infrastructure/docker/compose.yaml"
ENV_FILE="$REPO_ROOT/.env"
RUN_DIR="$REPO_ROOT/.run"
SERVICES=(orders-service inventory-service payments-service)

# Everything here also runs on bash 3.2, the version macOS ships, and can be sourced from zsh, its default shell: no
# associative arrays, no ${var,,}, no ${!name}.

# setting <NAME> <default>: what a service started by these scripts sees: .env, then the environment, then the default.
setting() {
    (
        set +u
        # shellcheck disable=SC1090
        [[ -f "$ENV_FILE" ]] && source "$ENV_FILE" >/dev/null 2>&1
        eval "value=\${$1}" # $1 is always a constant name written in this file
        echo "${value:-$2}"
    )
}

# service_port <service>: the port of its API
service_port() {
    case "$1" in
        orders-service) setting ORDERS_SERVICE_PORT 8081 ;;
        inventory-service) setting INVENTORY_SERVICE_PORT 8082 ;;
        payments-service) setting PAYMENTS_SERVICE_PORT 8083 ;;
        *) return 1 ;;
    esac
}

# management_port <service>: Actuator (health, info, prometheus) answers only on this port, never on the API port
# (PEND-F6-03). Prometheus scrapes the default ports (infrastructure/docker/observability/prometheus/prometheus.yml).
management_port() {
    case "$1" in
        orders-service) setting ORDERS_MANAGEMENT_PORT 9081 ;;
        inventory-service) setting INVENTORY_MANAGEMENT_PORT 9082 ;;
        payments-service) setting PAYMENTS_MANAGEMENT_PORT 9083 ;;
        *) return 1 ;;
    esac
}

# is_local_address <ipv4>: whether an interface of this Linux host owns the address (no ip/ifconfig needed)
is_local_address() {
    grep -A1 "|-- ${1//./\\.}\$" /proc/net/fib_trie 2>/dev/null | grep -q 'host LOCAL'
}

# Address of the services' management servers. The Prometheus container reaches the host as host.docker.internal
# (host-gateway). With Docker Engine on Linux that is the Docker bridge gateway, an address of this host, so the
# management server listens there: reachable from local containers and not from the network. With Docker Desktop
# (macOS, Windows/WSL, Linux) and rootless Docker the gateway belongs to a virtual machine or another network
# namespace, and a server cannot bind to it: 127.0.0.1 then. Override with MANAGEMENT_ADDRESS.
management_address() {
    local address gateway
    address="$(setting MANAGEMENT_ADDRESS "")"
    if [[ -z "$address" ]] && command -v docker >/dev/null 2>&1; then
        gateway="$(docker network inspect bridge --format '{{(index .IPAM.Config 0).Gateway}}' 2>/dev/null || true)"
        if [[ -n "$gateway" ]] && is_local_address "$gateway"; then
            address="$gateway"
        fi
    fi
    echo "${address:-127.0.0.1}"
}

# management_url <service> <path>: e.g. management_url inventory-service /actuator/health/readiness
management_url() {
    echo "http://$(management_address):$(management_port "$1")$2"
}

# port_in_use <address> <port>
port_in_use() {
    (exec 3<>"/dev/tcp/$1/$2") 2>/dev/null
}

# service_pid <service>: pid of the service started from this copy of the repository; fails when it is not running.
# The pid file outlives a reboot, and its number may belong to an unrelated process by then: only a process that runs
# this service's jar counts.
service_pid() {
    local pid arguments
    pid="$(cat "$RUN_DIR/$1.pid" 2>/dev/null)" || return 1
    [[ "$pid" =~ ^[0-9]+$ ]] || return 1
    if [[ -r "/proc/$pid/cmdline" ]]; then
        arguments="$(tr '\0' ' ' <"/proc/$pid/cmdline")"
    else
        arguments="$(ps -ww -p "$pid" -o args= 2>/dev/null || true)"
    fi
    [[ "$arguments" == *"$REPO_ROOT/$1/target/$1-"*".jar"* ]] || return 1
    echo "$pid"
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
