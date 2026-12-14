#!/usr/bin/env bash
# Regression test for scripts/ci-provision-maven.sh, without network access: a local server answers
# every request with HTTP 429 and "Retry-After: 3". The script must report the status, wait at least
# the advertised Retry-After (not only its own shorter backoff) and fail after the bounded attempts.
set -euo pipefail
cd "$(dirname "$0")/.."

work="$(mktemp -d)"
trap 'kill "${server_pid:-0}" 2>/dev/null || true; rm -rf "$work"' EXIT

cat >"$work/server.py" <<'PY'
import http.server, sys
class Handler(http.server.BaseHTTPRequestHandler):
    def _limited(self):
        self.send_response(429); self.send_header("Retry-After", "3"); self.send_header("Content-Length", "0"); self.end_headers()
    do_GET = do_HEAD = _limited
    def log_message(self, *args):
        pass
server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
print(server.server_address[1], flush=True)
server.serve_forever()
PY
python3 "$work/server.py" >"$work/port" &
server_pid=$!
for _ in $(seq 1 50); do [[ -s "$work/port" ]] && break; sleep 0.1; done
port="$(cat "$work/port")"

start=$(date +%s)
set +e
MAVEN_USER_HOME="$work/m2" MVNW_REPOURL="http://127.0.0.1:$port/maven2" \
    PROVISION_MAX_ATTEMPTS=2 PROVISION_BACKOFF_SECONDS=1 \
    scripts/ci-provision-maven.sh >"$work/out" 2>&1
code=$?
set -e
elapsed=$(( $(date +%s) - start ))

fail() { echo "FAIL: $1"; cat "$work/out"; exit 1; }
[[ $code -ne 0 ]] || fail "expected a non-zero exit code"
grep -q "HTTP 429" "$work/out" || fail "the HTTP status was not reported"
grep -q "Retry-After 3s" "$work/out" || fail "the server's Retry-After was not reported"
(( elapsed >= 3 )) || fail "waited ${elapsed}s, less than the advertised Retry-After"
grep -q "Retrying in 3s" "$work/out" || fail "expected to wait exactly the Retry-After (3s > own backoff of 1s)"
echo "ok: 429 reported, Retry-After honoured (${elapsed}s), bounded failure"

# A Retry-After above the cap is clamped: the run must not stall for whatever the server asks.
set +e
MAVEN_USER_HOME="$work/m2" MVNW_REPOURL="http://127.0.0.1:$port/maven2" \
    PROVISION_MAX_ATTEMPTS=2 PROVISION_BACKOFF_SECONDS=1 PROVISION_MAX_RETRY_AFTER_SECONDS=2 \
    scripts/ci-provision-maven.sh >"$work/out" 2>&1
set -e
grep -q "Retrying in 2s" "$work/out" || fail "a Retry-After above the cap was not clamped to 2s"
echo "ok: Retry-After clamped to the configured maximum"
