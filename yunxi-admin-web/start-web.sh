#!/usr/bin/env bash
set -euo pipefail

PORT="${1:-5174}"
WEB_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(dirname "$WEB_ROOT")"
bash "$REPO_ROOT/scripts/free-frontend-port.sh" "$PORT" 'yunxi-admin-web'

echo "==> npm install ($WEB_ROOT)"
npm --prefix "$WEB_ROOT" install

echo "==> npm run build (type-check + vite build)"
npm --prefix "$WEB_ROOT" run build

echo "==> npm run preview on http://localhost:${PORT}/admin/"
exec npm --prefix "$WEB_ROOT" run preview -- --port "$PORT" --strictPort
