#!/usr/bin/env bash
# Retakes the README screenshots of the Sources screen from the local test Confluence (docker-compose.yml) with the plugin installed.
# Needs node, Google Chrome (or CHROME_PATH) and the users created by scripts/confluence-test-sources-approval.sh (run that first once).
# Admin credentials like the other scripts. The sample data on the pictures is defined in scripts/screenshots/take-screenshots.js.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# the packages are installed first, exactly as package-lock.json says and without their install scripts: nothing they run sees the passwords
cd "$ROOT/scripts/screenshots"
[[ -d node_modules ]] || npm ci --ignore-scripts --no-audit --no-fund
ENV_FILE="$ROOT/confluence-test.env"
if [[ -f "$ENV_FILE" ]]; then set -a; . "$ENV_FILE"; set +a; fi
: "${CONFLUENCE_ADMIN_USER:?set CONFLUENCE_ADMIN_USER (or create confluence-test.env)}"
: "${CONFLUENCE_ADMIN_PASSWORD:?set CONFLUENCE_ADMIN_PASSWORD (or create confluence-test.env)}"
: "${E2E_SPACE_ADMIN_PASSWORD:?set E2E_SPACE_ADMIN_PASSWORD in confluence-test.env}"
node take-screenshots.js "$ROOT/src/main/resources/images"
echo "Screenshots written to src/main/resources/images. Look at every one of them before committing: no customer codes, no real hosts."
