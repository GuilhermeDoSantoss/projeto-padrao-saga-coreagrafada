#!/usr/bin/env bash
# Starts the three services from their executable jars (build first with ./mvnw -DskipTests package)
# and waits for each readiness probe. Logs: .run/<service>.log. Profile: demo unless SPRING_PROFILES_ACTIVE is set.
# Usage: scripts/start-services.sh [service ...]   (default: all three)
set -euo pipefail
source "$(dirname "$0")/lib.sh"
load_env
mkdir -p "$RUN_DIR"

targets=("$@")
[[ ${#targets[@]} -eq 0 ]] && targets=("${SERVICES[@]}")
# The local stack is the demonstration environment: API docs and the simulated provider's scenarios (decision
# D11). Override with SPRING_PROFILES_ACTIVE= (empty) to run with the production-like defaults.
export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE-demo}"
read -r -a java_opts <<<"${SERVICE_JAVA_OPTS:--Xmx256m -XX:+UseSerialGC}"
# the API ports stay on loopback (application.yml); the management ports go where Prometheus can scrape them
MANAGEMENT_ADDRESS="$(management_address)"
export MANAGEMENT_ADDRESS

for service in "${targets[@]}"; do
    [[ -n "${SERVICE_PORT[$service]:-}" ]] || die "unknown service: $service"
    jar="$(find "$REPO_ROOT/$service/target" -maxdepth 1 -name "$service-*.jar" ! -name '*-plain.jar' 2>/dev/null | head -1)"
    [[ -n "$jar" ]] || die "$service jar not found; run ./mvnw -DskipTests package first"
    pid_file="$RUN_DIR/$service.pid"
    if [[ -f "$pid_file" ]] && kill -0 "$(cat "$pid_file")" 2>/dev/null; then
        warn "$service already running (pid $(cat "$pid_file"))"
        continue
    fi
    info "starting $service on port ${SERVICE_PORT[$service]} (management ${MANAGEMENT_ADDRESS}:${MANAGEMENT_PORT[$service]})"
    nohup java "${java_opts[@]}" -jar "$jar" >"$RUN_DIR/$service.log" 2>&1 &
    echo $! >"$pid_file"
done

for service in "${targets[@]}"; do
    url="$(management_url "$service" /actuator/health/readiness)"
    for _ in $(seq 1 90); do
        if curl -fsS "$url" >/dev/null 2>&1; then
            ok "$service is ready ($url)"
            continue 2
        fi
        if ! kill -0 "$(cat "$RUN_DIR/$service.pid")" 2>/dev/null; then
            tail -n 40 "$RUN_DIR/$service.log" >&2 || true
            die "$service exited during startup (see .run/$service.log)"
        fi
        sleep 2
    done
    die "$service did not become ready in time (see .run/$service.log)"
done
