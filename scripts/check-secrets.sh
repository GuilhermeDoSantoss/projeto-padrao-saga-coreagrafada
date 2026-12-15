#!/usr/bin/env bash
# Scans for secrets with gitleaks (same image and version as CI):
#   1. the whole git history (what is already committed)
#   2. staged changes (what is about to be committed)
# The local .env is git-ignored and is intentionally not scanned.
set -euo pipefail
source "$(dirname "$0")/lib.sh"
command -v docker >/dev/null || die "docker is required to run gitleaks"

GITLEAKS_IMAGE="zricethezav/gitleaks:v8.30.1@sha256:c00b6bd0aeb3071cbcb79009cb16a60dd9e0a7c60e2be9ab65d25e6bc8abbb7f" # official image, Docker Hub mirror of ghcr.io/gitleaks/gitleaks
gitleaks() {
    docker run --rm -v "$REPO_ROOT:/repo:ro" -w /repo "$GITLEAKS_IMAGE" "$@"
}

info "gitleaks: git history"
gitleaks git . --redact --no-banner
info "gitleaks: staged changes"
gitleaks git . --pre-commit --staged --redact --no-banner
ok "no secrets detected"
