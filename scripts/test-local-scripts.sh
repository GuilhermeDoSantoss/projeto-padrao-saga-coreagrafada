#!/usr/bin/env bash
# Tests of the scripts a newcomer runs first (lib.sh, init-env.sh, start-services.sh, stop-services.sh), without
# Docker, Java or a running stack: they work on a throwaway copy, with stand-ins for docker, java and curl.
# CI also runs it inside the bash:3.2 image, the version macOS ships.
#   scripts/test-local-scripts.sh
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"
background=()
cleanup() {
    for pid in ${background[@]+"${background[@]}"}; do kill "$pid" 2>/dev/null || true; done
    rm -rf "$work"
}
trap cleanup EXIT

copy="$work/repo"
mkdir -p "$copy" "$work/bin"
cp -R "$root/scripts" "$root/.env.example" "$copy/"
for service in orders-service inventory-service payments-service; do
    mkdir -p "$copy/$service/target"
    # a stand-in for the service: a process whose command line names the jar, as `java -jar` does; $0.up says it is up
    echo 'echo $$ >"$0.up"; while true; do sleep 0.2; done' >"$copy/$service/target/$service-0.1.0-SNAPSHOT.jar"
done
cat >"$work/bin/docker" <<'STUB'
#!/usr/bin/env bash
[[ "$1 $2 $3" == "network inspect bridge" ]] && echo "${STUB_GATEWAY:-}"
exit 0
STUB
cat >"$work/bin/java" <<'STUB'
#!/usr/bin/env bash
while [[ $# -gt 0 && "$1" != -jar ]]; do shift; done
[[ -n "${STUB_JAVA_FAILS:-}" ]] && { echo "Port already in use"; exit 1; }
export STUB_JAR="$2"
# as between fork and exec: for a moment the process is alive and its command line does not name the jar
[[ -n "${STUB_JAVA_SLOW:-}" ]] && exec bash -c 'sleep 1; exec bash "$STUB_JAR"'
exec bash "$2"
STUB
# the readiness probe: answers when the stand-in on that port is up, or always with STUB_ANSWERS (another program)
cat >"$work/bin/curl" <<'STUB'
#!/usr/bin/env bash
[[ -n "${STUB_ANSWERS:-}" ]] && { sleep 0.5; exit 0; }
case "$*" in
    *:29081/*) service=orders-service ;;
    *:29082/*) service=inventory-service ;;
    *:29083/*) service=payments-service ;;
esac
kill -0 "$(cat "$STUB_COPY/$service/target/$service-0.1.0-SNAPSHOT.jar.up" 2>/dev/null)" 2>/dev/null
STUB
chmod +x "$work/bin/"*
export STUB_COPY="$copy"
export PATH="$work/bin:$PATH"
unset MANAGEMENT_ADDRESS ORDERS_SERVICE_PORT ORDERS_MANAGEMENT_PORT 2>/dev/null || true
# free high ports: the machine that runs this test may have the real stack up
ports=(ORDERS_SERVICE_PORT=28081 INVENTORY_SERVICE_PORT=28082 PAYMENTS_SERVICE_PORT=28083
    ORDERS_MANAGEMENT_PORT=29081 INVENTORY_MANAGEMENT_PORT=29082 PAYMENTS_MANAGEMENT_PORT=29083)

expect() { # description, expected, actual
    if [[ "$2" != "$3" ]]; then
        echo "FAIL: $1: expected [$2], got [$3]" >&2
        exit 1
    fi
    echo "ok: $1"
}
lib() { # runs an expression with lib.sh of the copy loaded
    bash -euo pipefail -c "source '$copy/scripts/lib.sh'; $1"
}

echo "bash $BASH_VERSION"

# --- ports and addresses
expect "default API port" 8081 "$(lib 'service_port orders-service')"
expect "default management port" 9083 "$(lib 'management_port payments-service')"
expect "unknown service is refused" refused "$(lib 'service_port shipping-service || echo refused')"
if [[ -r /proc/net/fib_trie ]]; then
    own="$(sed -n '/|-- /{h;n;/host LOCAL/{x;s/.*|-- //p;}}' /proc/net/fib_trie | grep -v '^127\.' | head -1 || true)"
    if [[ -n "$own" ]]; then
        expect "gateway that is a non-loopback address of this host is used" "$own" \
            "$(STUB_GATEWAY="$own" lib management_address)"
    fi
fi
expect "gateway inside the Docker Desktop VM is not used" 127.0.0.1 \
    "$(STUB_GATEWAY=192.0.2.1 lib management_address)"
expect "MANAGEMENT_ADDRESS wins" 10.1.2.3 "$(MANAGEMENT_ADDRESS=10.1.2.3 STUB_GATEWAY=192.0.2.1 lib management_address)"

# --- .env
"$copy/scripts/init-env.sh" >/dev/null
expect "no placeholder password is left" 0 "$(grep -c '^[A-Z_]*=change-me' "$copy/.env" || true)"
expect "a second init keeps the existing .env" kept "$("$copy/scripts/init-env.sh" >/dev/null 2>&1 || echo kept)"
sed 's/^MYSQL_HOST_PORT=.*/MYSQL_HOST_PORT=13306/; s/^KAFKA_HOST_PORT=.*/KAFKA_HOST_PORT=19092/' "$copy/.env" >"$work/env"
printf '%s\n' "${ports[@]}" >>"$work/env"
cp "$work/env" "$copy/.env"
expect "the database URL follows the host port" jdbc:mysql://localhost:13306/orders_db \
    "$(lib 'load_env; echo "$ORDERS_DB_URL"')"
expect "the Kafka address follows the host port" localhost:19092 "$(lib 'load_env; echo "$KAFKA_BOOTSTRAP_SERVERS"')"
expect "the collector URL follows the host port" http://localhost:4318 "$(lib 'load_env; echo "$OTEL_COLLECTOR_URL"')"
expect "the scripts use the ports of .env" "http://127.0.0.1:29082/x" \
    "$(STUB_GATEWAY='' lib 'management_url inventory-service /x')"

# --- a pid file that outlived a reboot: its number now belongs to an unrelated process
sleep 300 &
unrelated=$!
background+=("$unrelated")
mkdir -p "$copy/.run"
echo "$unrelated" >"$copy/.run/orders-service.pid"
expect "a reused pid is not the service" none "$(lib 'service_pid orders-service || echo none')"
"$copy/scripts/stop-services.sh" >/dev/null
expect "stop never signals an unrelated process" alive "$(kill -0 "$unrelated" 2>/dev/null && echo alive || echo killed)"
expect "the stale pid file is removed" removed "$([[ -e "$copy/.run/orders-service.pid" ]] || echo removed)"

# --- start, start again, stop
echo "$unrelated" >"$copy/.run/orders-service.pid"
"$copy/scripts/start-services.sh" >"$work/start.log" 2>&1 || { cat "$work/start.log" >&2; exit 1; }
expect "a reused pid does not keep the service from starting" 1 "$(grep -c 'starting orders-service' "$work/start.log")"
first="$(lib 'service_pid orders-service')"
"$copy/scripts/start-services.sh" >"$work/again.log" 2>&1
expect "a running service is not started twice" 3 "$(grep -c 'already running' "$work/again.log")"
expect "it is still the same process" "$first" "$(lib 'service_pid orders-service')"
"$copy/scripts/stop-services.sh" >/dev/null
expect "stop ends the service" stopped "$(kill -0 "$first" 2>/dev/null || echo stopped)"
ln -s "$copy" "$work/link"
"$work/link/scripts/start-services.sh" orders-service >/dev/null 2>&1
first="$(lib 'service_pid orders-service')"
"$copy/scripts/stop-services.sh" >/dev/null
expect "a service started through a symbolic link is stopped too" stopped "$(kill -0 "$first" 2>/dev/null || echo stopped)"
expect "stop with nothing running succeeds" ok "$("$copy/scripts/stop-services.sh" >/dev/null && echo ok)"

# --- a slow machine: the new process is alive, but its command line does not name the jar yet
expect "a service that is still being launched is not reported as dead" ready \
    "$(STUB_JAVA_SLOW=1 "$copy/scripts/start-services.sh" orders-service >"$work/slow.log" 2>&1 && echo ready ||
        tail -1 "$work/slow.log")"
"$copy/scripts/stop-services.sh" >/dev/null

# --- a service that dies at startup while something else answers its readiness URL
expect "a dead service is never reported as ready" failed \
    "$(STUB_JAVA_FAILS=1 STUB_ANSWERS=1 "$copy/scripts/start-services.sh" orders-service >"$work/dead.log" 2>&1 || echo failed)"
expect "and its log is shown" 1 "$(grep -c 'Port already in use' "$work/dead.log")"
if command -v python3 >/dev/null; then
    python3 -c 'import socket, time
s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
s.bind(("127.0.0.1", 28081)); s.listen(); time.sleep(300)' &
    background+=("$!")
    for _ in $(seq 1 50); do lib 'port_in_use 127.0.0.1 28081' && break; sleep 0.1; done
    expect "a port in use stops the start with an explanation" 1 \
        "$("$copy/scripts/start-services.sh" orders-service 2>&1 | grep -c '127.0.0.1:28081 is already in use' || true)"
fi
echo "all local script tests passed"
