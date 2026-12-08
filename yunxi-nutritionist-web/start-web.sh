#!/usr/bin/env bash
set -euo pipefail

PORT="${1:-${PORT:-5173}}"
WEB_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(dirname "$WEB_ROOT")"
LOG_DIR="$REPO_ROOT/logs/nutritionist-web"
mkdir -p "$LOG_DIR"
bash "$REPO_ROOT/scripts/free-frontend-port.sh" "$PORT" 'yunxi-nutritionist-web,server/bff.js'
export PORT

echo "==> 启动 BFF + Vite（http://localhost:${PORT}）"
echo "==> 日志：$LOG_DIR/dev.log"

# 凭证与上游配置统一从模块根 .env（模板见 .env.example）或环境变量读取，解析见 server/config.js。
if [[ ! -f "$WEB_ROOT/.env" ]]; then
  echo "==> 未找到 .env：dev 回退平台用户 Basic；生产部署须按 .env.example 创建 .env 并填入应用凭证三头"
fi

cd "$WEB_ROOT"
npm run dev 2>&1 | tee "$LOG_DIR/dev.log"
