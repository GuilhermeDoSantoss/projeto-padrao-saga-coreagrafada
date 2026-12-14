#!/usr/bin/env bash
# Provisions the pinned Maven distribution through the Maven Wrapper with a bounded number of
# attempts and capped backoff. Every failure prints the HTTP status of the distribution URL, so a
# red CI run always shows *why* the download failed (the wrapper itself uses `wget -q`).
#
# Environment (all optional):
#   PROVISION_MAX_ATTEMPTS     default 4
#   PROVISION_BACKOFF_SECONDS  default 10 (doubles after each failure: 10s, 20s, 40s)
#   MVNW_REPOURL               standard wrapper override of the repository base URL
set -euo pipefail

cd "$(dirname "$0")/.."
max_attempts="${PROVISION_MAX_ATTEMPTS:-4}"
backoff="${PROVISION_BACKOFF_SECONDS:-10}"

url="$(grep '^distributionUrl=' .mvn/wrapper/maven-wrapper.properties | cut -d= -f2-)"
if [[ -n "${MVNW_REPOURL:-}" ]]; then
    url="${MVNW_REPOURL%/}/${url#*/maven2/}"
fi

for attempt in $(seq 1 "$max_attempts"); do
    if ./mvnw -v; then
        echo "Maven provisioned on attempt $attempt"
        exit 0
    fi
    status="$(curl -sS -o /dev/null -w '%{http_code} (ip %{remote_ip})' --max-time 30 "$url" 2>&1 || true)"
    echo "::warning::Maven distribution download failed (attempt $attempt/$max_attempts); $url -> HTTP $status"
    if [[ "$attempt" -lt "$max_attempts" ]]; then
        echo "Retrying in ${backoff}s"
        sleep "$backoff"
        backoff=$((backoff * 2))
    fi
done

echo "::error::Could not provision Maven from $url after $max_attempts attempts (last status: HTTP $status)"
exit 1
