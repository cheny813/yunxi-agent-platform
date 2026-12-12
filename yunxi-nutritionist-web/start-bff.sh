#!/usr/bin/env bash
set -euo pipefail

# 启动 Java BFF（凭证注入收口在本脚本；前端 start-web.sh 不再读任何凭证）。
# 启动前会经端口守卫强制停掉可识别为本仓 BFF 的旧实例，避免端口冲突静默失败。
# 用法示例：
#   ./start-bff.sh              # 启动 Java BFF（端口 8081，日志写入 logs/nutritionist-web/bff.log）
#   ./start-bff.sh 8090         # 自定义端口
#   BFF_PORT=8090 ./start-bff.sh  # 等价的自定义端口写法
PORT="${1:-${BFF_PORT:-8081}}"
WEB_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(dirname "$WEB_ROOT")"
LOG_DIR="$REPO_ROOT/logs/nutritionist-web"
mkdir -p "$LOG_DIR"

# ===== 应用凭证三头：在平台管理控制台（yunxi-admin-web，默认 http://localhost:5174/admin/）
#       登记租户 → 注册应用 → 创建凭证后，把三项真实值填进下面的占位符。 =====
export YUNXI_BFF_APP_ID="<appId>"
export YUNXI_BFF_KEY_ID="<keyId>"
export YUNXI_BFF_SECRET="<secret>"

# 平台地址：默认 http://localhost:40001（java-bff 内置默认）；非默认端口时在下面一行解开注释。
# export YUNXI_BFF_BASE_URL="http://localhost:40001"

# fail-fast：占位符未替换即中止，绝不以缺凭证状态启动 BFF。
for name in YUNXI_BFF_APP_ID YUNXI_BFF_KEY_ID YUNXI_BFF_SECRET; do
  value="${!name:-}"
  if [[ -z "$value" || "$value" == *"<"* ]]; then
    echo "凭证未配置: $name。请在本脚本顶部填入平台管理控制台签发的真实值（勿写入前端 .env）。" >&2
    exit 1
  fi
done

# 端口释放：仅停止可识别为本仓示例 BFF 的占用进程。
# spring-boot:run 在 Spring Boot 3.5+ 经临时 argfile（spring-boot-<id>.argfile）传递 classpath，
# 命令行不再含 spring-boot:run 与模块路径，故额外以 BFF 主类名识别该形态。
bash "$REPO_ROOT/scripts/free-frontend-port.sh" "$PORT" 'nutritionist-bff,java-bff,spring-boot:run,NutritionistBffApplication'

echo "==> 启动 Java BFF（http://localhost:${PORT}）"
cd "$WEB_ROOT"
mvn -f java-bff/pom.xml spring-boot:run > "$LOG_DIR/bff.log" 2>&1 &
BFF_PID=$!

cleanup() {
  pkill -P "$BFF_PID" 2>/dev/null || true
  kill "$BFF_PID" 2>/dev/null || true
}
trap cleanup EXIT

# fail-fast：BFF 进程退出或超时未监听端口即中止。
ready=0
for _ in $(seq 1 60); do
  if ! kill -0 "$BFF_PID" 2>/dev/null; then break; fi
  if (echo > "/dev/tcp/127.0.0.1/${PORT}") >/dev/null 2>&1; then ready=1; break; fi
  sleep 2
done
if [[ "$ready" -ne 1 ]]; then
  echo "Java BFF 未在端口 ${PORT} 就绪，已中止启动。日志：$LOG_DIR/bff.log" >&2
  exit 1
fi

echo "==> Java BFF 已就绪；日志：$LOG_DIR/bff.log（Ctrl+C 停止时一并回收 BFF 进程）"
wait "$BFF_PID"
