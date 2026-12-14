#!/usr/bin/env bash
# Creates a local .env from .env.example, replacing every "change-me" password with a random value.
# The generated file is git-ignored and must never be committed.
set -euo pipefail
source "$(dirname "$0")/lib.sh"

if [[ -f "$ENV_FILE" && "${1:-}" != "--force" ]]; then
    die ".env already exists (use --force to regenerate; existing database volumes keep the old passwords)"
fi

random_secret() {
    LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c 24
}

tmp="$(mktemp)"
while IFS= read -r line || [[ -n "$line" ]]; do
    if [[ "$line" =~ ^([A-Z_]+_PASSWORD)=change-me ]]; then
        printf '%s=%s\n' "${BASH_REMATCH[1]}" "$(random_secret)" >>"$tmp"
    else
        printf '%s\n' "$line" >>"$tmp"
    fi
done <"$REPO_ROOT/.env.example"
mv "$tmp" "$ENV_FILE"
chmod 600 "$ENV_FILE"
ok ".env created with random local passwords (permissions 600)"
