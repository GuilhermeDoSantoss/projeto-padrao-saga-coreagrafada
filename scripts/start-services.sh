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
    port="$(service_port "$service")" || die "unknown service: $service"
    jar="$(find "$REPO_ROOT/$service/target" -maxdepth 1 -name "$service-*.jar" ! -name '*-plain.jar' 2>/dev/null | head -1)"
    [[ -n "$jar" ]] || die "$service jar not found; run ./mvnw -DskipTests package first"
    if pid="$(service_pid "$service")"; then
        warn "$service already running (pid $pid)"
        continue
    fi
    # without this check, another copy of the service on the port would answer the readiness probe below
    management_port="$(management_port "$service")"
    for address in "127.0.0.1:$port" "$MANAGEMENT_ADDRESS:$management_port"; do
        if port_in_use "${address%:*}" "${address##*:}"; then
            die "$service cannot start: $address is already in use, by another program or by services started from" \
                "another copy of this repository. Stop it, or choose another port in .env (see .env.example)"
        fi
    done
    info "starting $service on port $port (management $MANAGEMENT_ADDRESS:$management_port)"
    nohup java ${java_opts[@]+"${java_opts[@]}"} -jar "$jar" >"$RUN_DIR/$service.log" 2>&1 &
    echo $! >"$RUN_DIR/$service.pid"
done

for service in "${targets[@]}"; do
    url="$(management_url "$service" /actuator/health/readiness)"
    for _ in $(seq 1 90); do
        # an answer counts only if it is this service that is still running
        if curl -fsS "$url" >/dev/null 2>&1 && service_pid "$service" >/dev/null; then
            ok "$service is ready ($url)"
            continue 2
        fi
        # not service_pid: right after the launch the command line of the new process does not name the jar yet
        if ! kill -0 "$(cat "$RUN_DIR/$service.pid")" 2>/dev/null; then
            tail -n 40 "$RUN_DIR/$service.log" >&2 || true
            die "$service exited during startup (see .run/$service.log)"
        fi
        sleep 2
    done
    die "$service did not become ready in time (see .run/$service.log)"
done
