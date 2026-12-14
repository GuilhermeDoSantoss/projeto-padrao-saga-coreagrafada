#!/usr/bin/env bash
# Stops the local infrastructure. Pass --volumes to also delete Kafka/MySQL/PostgreSQL data.
set -euo pipefail
source "$(dirname "$0")/lib.sh"
require_env_file

if [[ "${1:-}" == "--volumes" ]]; then
    warn "removing containers AND data volumes"
    compose --profile core --profile tools down --volumes
else
    compose --profile core --profile tools down
fi
ok "infrastructure stopped"
