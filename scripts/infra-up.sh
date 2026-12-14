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
compose "${args[@]}" up -d --wait --wait-timeout 180
compose "${args[@]}" ps --format 'table {{.Service}}\t{{.Status}}\t{{.Ports}}'
ok "infrastructure is healthy"
