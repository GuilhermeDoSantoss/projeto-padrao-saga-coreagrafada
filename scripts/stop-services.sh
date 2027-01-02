#!/usr/bin/env bash
# Stops services started by scripts/start-services.sh (graceful SIGTERM, then SIGKILL after 30s).
set -euo pipefail
source "$(dirname "$0")/lib.sh"

for service in "${SERVICES[@]}"; do
    pid_file="$RUN_DIR/$service.pid"
    [[ -f "$pid_file" ]] || continue
    # a pid that now belongs to another process (the machine was restarted) is never signalled
    if ! service_pid "$service" >/dev/null && kill -0 "$(cat "$pid_file")" 2>/dev/null; then
        warn "$service: pid $(cat "$pid_file") belongs to another program now; it was left alone"
    fi
    if pid="$(service_pid "$service")"; then
        info "stopping $service (pid $pid)"
        kill "$pid"
        for _ in $(seq 1 30); do
            kill -0 "$pid" 2>/dev/null || break
            sleep 1
        done
        kill -0 "$pid" 2>/dev/null && kill -9 "$pid"
    fi
    rm -f "$pid_file"
done
ok "services stopped"
