#!/usr/bin/env bash
# Fails if the same image is pinned to different tags in Docker Compose and in the Testcontainers tests,
# so integration tests always exercise the versions that run locally.
set -euo pipefail
source "$(dirname "$0")/lib.sh"

status=0
for image in mysql postgres apache/kafka jaegertracing/jaeger; do
    tags="$(grep -rhoE "[\"' ]${image}:[0-9][0-9A-Za-z._-]*" \
        "$COMPOSE_FILE" "$REPO_ROOT"/*/src/test/java 2>/dev/null \
        | sed -E "s#.*${image}:##" | sort -u)"
    count="$(printf '%s\n' "$tags" | grep -c . || true)"
    if [[ "$count" -eq 1 ]]; then
        ok "$image pinned consistently to $tags"
    else
        fail "$image has inconsistent or missing tags: $(echo "$tags" | tr '\n' ' ')"
        status=1
    fi
done
exit $status
