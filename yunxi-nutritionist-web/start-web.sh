#!/usr/bin/env bash
set -euo pipefail

# 只启动 Vite 前端（多页站）；Java BFF 由 start-bff.sh 单独启动（凭证注入收口在该脚本）。
# 前端把 /api /v1 /js /bff 代理到 Java BFF（默认 http://localhost:8081），BFF 未启动时代理路径会失败。
# 用法示例：
#   ./start-web.sh            # 前台启动 Vite（端口 5173，日志同步写入 logs/nutritionist-web/dev.log）
#   ./start-web.sh 3000       # 自定义端口
#   PORT=3000 ./start-web.sh  # 等价的自定义端口写法
PORT="${1:-${PORT:-5173}}"
WEB_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(dirname "$WEB_ROOT")"
LOG_DIR="$REPO_ROOT/logs/nutritionist-web"
mkdir -p "$LOG_DIR"

# 端口释放：仅停止可识别为本仓前端的占用进程。
bash "$REPO_ROOT/scripts/free-frontend-port.sh" "$PORT" 'yunxi-nutritionist-web'
export PORT

echo "==> 启动 Vite（http://localhost:${PORT}）"
echo "==> 日志：$LOG_DIR/dev.log（/api /v1 /js /bff 代理到 Java BFF 默认 http://localhost:8081）"
npm run dev 2>&1 | tee "$LOG_DIR/dev.log"
