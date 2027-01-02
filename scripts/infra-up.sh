#!/usr/bin/env bash
# Starts the local infrastructure and waits until every container is healthy.
# Usage: scripts/infra-up.sh [profile ...]   (default: core; also available: tools)
set -euo pipefail
source "$(dirname "$0")/lib.sh"
require_env_file
command -v docker >/dev/null || die "docker is not installed"

profiles=("$@")
[[ ${#profiles[@]} -eq 0 ]] && profiles=(core)
args=()
for profile in "${profiles[@]}"; do
    args+=(--profile "$profile")
done

info "starting profiles: ${profiles[*]}"
if ! compose "${args[@]}" up -d --wait --wait-timeout 180; then
    compose "${args[@]}" ps --all --format 'table {{.Service}}\t{{.Status}}' >&2
    fail "the infrastructure did not become healthy; the reason is in the logs of the container above:"
    fail "  docker compose -f infrastructure/docker/compose.yaml --env-file .env logs <service>"
    die "if mysql or postgres is unhealthy because .env changed after their first start, their volumes keep the old" \
        "users and passwords: scripts/infra-down.sh --volumes recreates them (it deletes the local data)"
fi
compose "${args[@]}" ps --format 'table {{.Service}}\t{{.Status}}\t{{.Ports}}'
ok "infrastructure is healthy"
