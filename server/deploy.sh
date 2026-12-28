#!/usr/bin/env bash
# Runs on the home server, in ~/Downloads/web-two-way-radio, after CI has unpacked a new version there.
set -euo pipefail
export PATH="/usr/local/bin:/opt/homebrew/bin:$PATH"
cd "$(dirname "$0")/.."

# Also recreates the container when only .env changed. Fails when the server does not become healthy.
if ! docker compose up -d --build --wait --wait-timeout 120; then
    docker compose logs --tail 50 server
    exit 1
fi
# Only this project's old images: other projects share this Docker.
docker image prune -f --filter label=com.docker.compose.project=web-two-way-radio
