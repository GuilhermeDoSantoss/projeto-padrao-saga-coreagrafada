#!/usr/bin/env bash
# Validates the Prometheus rules with the same Prometheus image the stack runs (read from compose.yaml):
#   1. promtool check rules: syntax, PromQL and templates of alerts.yml;
#   2. promtool test rules:  the unit tests in alerts-test.yml (normal state, firing, recovery, no data and the
#      false positives each rule was written to avoid).
# Needs Docker. Used locally and by the CI "Build, unit and architecture tests" job.
set -euo pipefail
source "$(dirname "$0")/lib.sh"

rules_dir="$REPO_ROOT/infrastructure/docker/observability/prometheus"
image="$(grep -oE 'prom/prometheus:v[0-9][0-9A-Za-z._-]*' "$COMPOSE_FILE" | head -n1)"
[[ -n "$image" ]] || { fail "prom/prometheus image not found in $COMPOSE_FILE"; exit 1; }

promtool() {
    docker run --rm -v "$rules_dir:/rules:ro" -w /rules --entrypoint promtool "$image" "$@"
}

info "promtool from $image"
promtool check rules alerts.yml
promtool test rules alerts-test.yml
ok "alert and recording rules are valid and their unit tests pass"
