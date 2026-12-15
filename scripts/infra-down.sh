#!/usr/bin/env bash
# Stops the local infrastructure (every profile: core, tools, observability). Pass --volumes to also delete the data
# volumes (Kafka, MySQL, PostgreSQL, Loki, Prometheus, Grafana).
set -euo pipefail
source "$(dirname "$0")/lib.sh"
require_env_file

if [[ "${1:-}" == "--volumes" ]]; then
    warn "removing containers AND data volumes"
    compose --profile core --profile tools --profile observability down --volumes
else
    compose --profile core --profile tools --profile observability down
fi
ok "infrastructure stopped"
