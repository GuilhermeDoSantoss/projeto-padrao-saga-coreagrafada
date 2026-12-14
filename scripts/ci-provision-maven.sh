#!/usr/bin/env bash
# Provisions the pinned Maven distribution through the Maven Wrapper with a bounded number of
# attempts and capped backoff. Every failure prints the HTTP status of the distribution URL, so a
# red CI run always shows *why* the download failed (the wrapper itself uses `wget -q`).
#
# When the repository rate-limits (HTTP 429, seen when many CI runs start at once) or is unavailable
# (503), the wait honours its Retry-After header, capped at PROVISION_MAX_RETRY_AFTER_SECONDS. A random
# jitter of up to half the backoff spreads concurrent runs so they do not retry in lockstep.
#
# Environment (all optional):
#   PROVISION_MAX_ATTEMPTS            default 4
#   PROVISION_BACKOFF_SECONDS         default 10 (doubles after each failure: 10s, 20s, 40s, plus jitter)
#   PROVISION_MAX_RETRY_AFTER_SECONDS default 120
#   MVNW_REPOURL                      standard wrapper override of the repository base URL
set -euo pipefail

cd "$(dirname "$0")/.."
max_attempts="${PROVISION_MAX_ATTEMPTS:-4}"
backoff="${PROVISION_BACKOFF_SECONDS:-10}"
max_retry_after="${PROVISION_MAX_RETRY_AFTER_SECONDS:-120}"
headers="$(mktemp)"
trap 'rm -f "$headers"' EXIT

url="$(grep '^distributionUrl=' .mvn/wrapper/maven-wrapper.properties | cut -d= -f2-)"
if [[ -n "${MVNW_REPOURL:-}" ]]; then
    url="${MVNW_REPOURL%/}/${url#*/maven2/}"
fi

for attempt in $(seq 1 "$max_attempts"); do
    if ./mvnw -v; then
        echo "Maven provisioned on attempt $attempt"
        exit 0
    fi
    : >"$headers"
    status="$(curl -sS -o /dev/null -D "$headers" -w '%{http_code} (ip %{remote_ip})' --max-time 30 "$url" 2>&1 || true)"
    # Retry-After in seconds (the HTTP-date form is ignored and the own backoff applies)
    retry_after="$(tr -d '\r' <"$headers" | awk 'tolower($1) == "retry-after:" && $2 ~ /^[0-9]+$/ {print $2}' | tail -1)"
    echo "::warning::Maven distribution download failed (attempt $attempt/$max_attempts); $url -> HTTP $status${retry_after:+, Retry-After ${retry_after}s}"
    if [[ "$attempt" -lt "$max_attempts" ]]; then
        wait_seconds=$((backoff + RANDOM % (backoff / 2 + 1)))
        if [[ -n "$retry_after" ]]; then
            if (( retry_after > max_retry_after )); then
                retry_after="$max_retry_after"
            fi
            if (( retry_after > wait_seconds )); then
                wait_seconds="$retry_after"
            fi
        fi
        echo "Retrying in ${wait_seconds}s"
        sleep "$wait_seconds"
        backoff=$((backoff * 2))
    fi
done

echo "::error::Could not provision Maven from $url after $max_attempts attempts (last status: HTTP $status)"
exit 1
