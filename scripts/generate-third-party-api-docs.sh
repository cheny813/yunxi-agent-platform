#!/usr/bin/env bash
set -euo pipefail

BASE_URL="${1:-http://localhost:40001}"
GROUP="${2:-third-party}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JSON_PATH="$ROOT/docs/guide/openapi/$GROUP.json"
MD_PATH="$ROOT/docs/guide/$GROUP-api.md"
mkdir -p "$(dirname "$JSON_PATH")"

echo "==> 拉取 $BASE_URL/v3/api-docs/$GROUP"
curl -fsSL "$BASE_URL/v3/api-docs/$GROUP" -o "$JSON_PATH"

PYTHON="$(command -v python3 || command -v python)"
"$PYTHON" "$ROOT/scripts/render_openapi_md.py" "$JSON_PATH" "$MD_PATH"
echo "==> 已生成 $JSON_PATH 与 $MD_PATH"
