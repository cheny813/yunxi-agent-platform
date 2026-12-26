#!/usr/bin/env bash
# yunxi Agent Platform 统一启动脚本（bash 版，与 start-yunxi.ps1 行为对齐）。
#
# 构建并启动后端（yunxi-app），可选一并拉起前端 dev server（yunxi-nutritionist-web）。
# 支持 Normal / Fast 两种模式：
#   Normal：先 mvn clean 打包安装全部上游模块，再启动（clean 保证资源改名/删除后产物无残留，
#           Maven 资源插件增量拷贝只增不删，残留旧目录会被打进 jar）；
#   Fast  ：跳过打包，直接启动（要求此前已 install）。
# 启动前会强制释放目标端口（结束占用该端口的任意旧实例），避免端口冲突导致静默失败。
#
# 用法：
#   ./start-yunxi.sh                    # 打包后启动（端口 40001，日志写入 tmp/app40001.log）
#   ./start-yunxi.sh --fast             # 快速启动（已打包）
#   ./start-yunxi.sh --web              # 一并拉起前端 dev server（http://localhost:5173）
#   ./start-yunxi.sh --port 8080        # 自定义后端端口
#   ./start-yunxi.sh --console          # 前台启动，日志直出控制台（Ctrl+C 停止）
set -euo pipefail

PORT=40001
FAST=0
WEB=0
CONSOLE=0
DASHSCOPE_KEY_ARG=''

while [[ $# -gt 0 ]]; do
    case "$1" in
        --fast) FAST=1 ;;
        --web) WEB=1 ;;
        --console) CONSOLE=1 ;;
        --port) PORT="$2"; shift ;;
        --dashscope-key) DASHSCOPE_KEY_ARG="$2"; shift ;;
        *) echo "未知参数: $1" >&2; exit 2 ;;
    esac
    shift
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

# 统一 JVM 输出编码为 UTF-8：Maven 主 JVM 与 fork 子 JVM（compiler 等）一律 UTF-8 输出。
UTF8_ARGS="-Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8"
export MAVEN_OPTS="$UTF8_ARGS"
export JAVA_TOOL_OPTIONS="$UTF8_ARGS"

# 按监听端口结束占用进程（覆盖 jar / mvn / 任意方式拉起的实例）。
stop_by_port() {
    local target="$1" owner
    if command -v lsof >/dev/null 2>&1; then
        for owner in $(lsof -nP -tiTCP:"$target" -sTCP:LISTEN 2>/dev/null || true); do
            echo "[INFO] 端口 $target 被 PID $owner 占用，正在终止..."
            kill -TERM "$owner" 2>/dev/null || true
        done
        sleep 1
        for owner in $(lsof -nP -tiTCP:"$target" -sTCP:LISTEN 2>/dev/null || true); do
            kill -KILL "$owner" 2>/dev/null || true
        done
    elif command -v fuser >/dev/null 2>&1; then
        fuser -k -n tcp "$target" 2>/dev/null || true
    elif command -v netstat >/dev/null 2>&1; then
        # Windows / Git Bash：无 lsof / fuser，用 netstat -ano 找 LISTENING 进程并以 taskkill 终止。
        for owner in $(netstat -ano | awk -v suf=":$target" '$4 == "LISTENING" && $2 ~ suf"$" {print $NF}' | sort -u); do
            [[ "$owner" =~ ^[0-9]+$ ]] || continue
            echo "[INFO] 端口 $target 被 PID $owner 占用，正在终止..."
            taskkill //F //PID "$owner" >/dev/null 2>&1 || kill -KILL "$owner" 2>/dev/null || true
        done
        sleep 1
    else
        echo "[WARN] 缺少 lsof / fuser / netstat，无法检测并释放端口 $target" >&2
    fi
}

# 大模型密钥：本脚本随仓库发布，不得携带任何真实密钥。密钥来源（按优先级）：
#   1. --dashscope-key 显式传入（不落地、不持久化）；
#   2. 仓库根 local-dev-secrets.sh（gitignored，本地自行创建：
#        DevDashscopeKey='<your-dashscope-api-key>'）；
#   3. 仓库根 local-dev-secrets.ps1（PowerShell 启动器共用的同一密钥文件，自动提取单行）；
#   4. 以上均缺失时拒绝启动——判定端点（remote-systemone 模式）无合法降级，缺 key 后端必然启动失败。
# 仅写入本进程环境作为子进程（后端 JVM）变量传递给模型服务；不读取系统/用户作用域旧值，防旧值劫持。
DEV_KEY=''
if [[ -n "$DASHSCOPE_KEY_ARG" ]]; then
    DEV_KEY="$DASHSCOPE_KEY_ARG"
elif [[ -f "$SCRIPT_DIR/local-dev-secrets.sh" ]]; then
    # shellcheck disable=SC1091
    . "$SCRIPT_DIR/local-dev-secrets.sh"
    DEV_KEY="${DevDashscopeKey:-}"
elif [[ -f "$SCRIPT_DIR/local-dev-secrets.ps1" ]]; then
    DEV_KEY="$(grep -E '^[[:space:]]*\$DevDashscopeKey' "$SCRIPT_DIR/local-dev-secrets.ps1" | head -1 \
        | sed -e "s/^[^=]*=[[:space:]]*['\"]//" -e "s/['\"][[:space:]]*$//")"
fi
if [[ -z "$DEV_KEY" ]]; then
    echo "缺少模型密钥：请以 --dashscope-key 传入，或在仓库根创建 local-dev-secrets.sh（gitignored）并写入" >&2
    echo "  DevDashscopeKey='<your-dashscope-api-key>'。真实密钥不得写入任何随仓库发布的文件；泄露请立即在 DashScope 控制台吊销并更换。" >&2
    exit 1
fi
export DASHSCOPE_API_KEY="$DEV_KEY"
# OpenAI 兼容 provider：DashScope 新版模型只暴露兼容端点，经框架 OpenAIModelProvider 的环境变量口子注入。
export OPENAI_BASE_URL='https://dashscope.aliyuncs.com/compatible-mode/v1'
export OPENAI_API_KEY="$DEV_KEY"
# 本地开发默认口令，与前端 dev 代理硬编码的 admin:yunxi-dev-pass 保持一致，浏览器请求经代理透明鉴权。
# 每次启动把管理员口令重置回 dev 口令：口令真相源在数据库，管理端改过口令后库中凭证会与 dev 口令分叉；
# reset 保证本脚本启动的后端口令恒等于 yunxi-dev-pass。生产部署不通过此脚本启动，经网关鉴权。
export YUNXI_SECURITY_USER_PASSWORD='yunxi-dev-pass'
export YUNXI_SECURITY_RESET_ADMIN_CREDENTIAL='true'

# PostgreSQL 前置检查：ConfigCenter 默认后端为 postgres，数据库不可达时应用 fail-fast 且报错只在日志里。
# 只探测、不自动拉起 Docker——用户自行决定何时启停容器。
POSTGRES_JDBC_URL="${POSTGRES_JDBC_URL:-jdbc:postgresql://localhost:5432/yunxi_agent_platform}"
export POSTGRES_JDBC_URL
export POSTGRES_USER="${POSTGRES_USER:-postgres}"
export POSTGRES_PASSWORD="${POSTGRES_PASSWORD:-postgres}"
PG_HOST="$(echo "$POSTGRES_JDBC_URL" | sed -n 's|.*jdbc:postgresql://\([^:/]*\).*|\1|p')"
PG_PORT="$(echo "$POSTGRES_JDBC_URL" | sed -n 's|.*jdbc:postgresql://[^:/]*:\([0-9]*\).*|\1|p')"
PG_HOST="${PG_HOST:-localhost}"
PG_PORT="${PG_PORT:-5432}"
if timeout 2 bash -c "exec 3<>/dev/tcp/$PG_HOST/$PG_PORT" 2>/dev/null; then
    echo "==> PostgreSQL 可达: $PG_HOST:$PG_PORT"
else
    echo "PostgreSQL 不可达 ($PG_HOST:$PG_PORT)，ConfigCenter 唯一真相源将无法启动。" >&2
    echo "请先启动 Docker PostgreSQL：" >&2
    echo "  docker compose -f deploy/infra/docker-compose.yml up -d postgres" >&2
    exit 1
fi

# 释放目标端口，避免旧实例端口冲突导致静默失败。
stop_by_port "$PORT"

# 构建（Normal 模式）：clean 后安装全部上游模块到本地仓库。
# 必须带 clean：Maven 资源插件增量拷贝"只增不删"，资源改名/删除后 target/classes
# 会残留旧目录并被打进 jar；端口已在上方释放，jar 不被运行中 JVM 锁定，clean 可正常删除。
if [[ $FAST -eq 0 ]]; then
    echo "==> 正在打包安装后端模块（mvn -o clean -pl yunxi-app -am install -DskipTests）..."
    mvn -o clean -pl yunxi-app -am install -DskipTests
fi

# 启动命令：优先用已构建的 fat jar（含全部依赖，不依赖本地仓库的旧模块 jar）；
# 找不到 jar 时回退 spring-boot:run（此时要求此前已 mvn install）。
# 统一为命令数组，前台与后台共用同一份定义，不存在两套启动形态。
EXEC_JAR="$(ls -t "$SCRIPT_DIR"/yunxi-app/target/yunxi-app-*-exec.jar 2>/dev/null | head -1 || true)"

if [[ -n "$EXEC_JAR" ]]; then
    echo "==> 使用 fat jar 启动: $(basename "$EXEC_JAR")"
    BACKEND_CMD=(java -jar "$EXEC_JAR" "--server.port=$PORT")
else
    echo "==> 未找到 fat jar，回退 spring-boot:run（需已 mvn install）"
    BACKEND_CMD=(mvn -o -pl yunxi-app spring-boot:run "-Dspring-boot.run.arguments=--server.port=$PORT")
fi

# 前台控制台模式：日志实时可见（Ctrl+C 停止）。
if [[ $CONSOLE -eq 1 ]]; then
    echo "==> 前台启动后端（端口 $PORT，日志输出到控制台，Ctrl+C 停止）..."
    echo "    管理员口令: $YUNXI_SECURITY_USER_PASSWORD"
    "${BACKEND_CMD[@]}"
    exit 0
fi

# 后台启动：脱离当前会话与控制终端。
# 终端关闭 / SSH 断开 / 会话注销时，shell 收到 SIGHUP 并连带终止同一会话的后台作业，
# 后端 JVM 随之被杀、端口瞬间释放（表现为“后端莫名消失”）。
# setsid 创建新会话，新会话没有控制终端，从根上排除该事件来源；
# 无 setsid 时退化为 nohup（忽略 SIGHUP）；stdin 接 /dev/null 防止进程等待输入而挂起。
# 启动 PID 写入全局变量 DETACHED_PID（不用命令替换，避免子 shell 额外包裹）。
start_detached() {
    local log_path="$1"
    shift
    if command -v setsid >/dev/null 2>&1; then
        setsid "$@" > "$log_path" 2>&1 < /dev/null &
    else
        nohup "$@" > "$log_path" 2>&1 < /dev/null &
    fi
    DETACHED_PID=$!
    disown "$DETACHED_PID" 2>/dev/null || true
}

# 后台启动后端，日志写入 tmp/app<Port>.log。
echo "==> 正在启动后端（端口 $PORT）..."
BACKEND_LOG="$SCRIPT_DIR/tmp/app$PORT.log"
mkdir -p "$(dirname "$BACKEND_LOG")"
start_detached "$BACKEND_LOG" "${BACKEND_CMD[@]}"
BACKEND_PID="$DETACHED_PID"
echo "后端 PID = $BACKEND_PID；日志: $BACKEND_LOG"

# 轮询健康检查，直到就绪或超时。
echo "==> 等待后端就绪（轮询 /actuator/health）..."
READY=0
for _ in $(seq 1 60); do
    CODE="$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$PORT/actuator/health" 2>/dev/null || true)"
    if [[ "$CODE" == "200" ]]; then READY=1; break; fi
    sleep 2
done
if [[ $READY -ne 1 ]]; then
    echo "后端未在预期时间内就绪，详见 $BACKEND_LOG" >&2
    exit 1
fi
echo "==> 后端就绪: http://localhost:$PORT/actuator/health"

# 可选：一并拉起前端 dev server。
if [[ $WEB -eq 1 ]]; then
    echo "==> 正在启动前端（yunxi-nutritionist-web）..."
    # 释放 5173：vite 端口被占时会静默 +1，浏览器仍访问 5173 会命中旧实例。
    stop_by_port 5173
    (
        cd "$SCRIPT_DIR/yunxi-nutritionist-web"
        [[ -d node_modules ]] || npm install
        start_detached "$SCRIPT_DIR/tmp/web5173.log" npm run dev
    )
    echo "    前端: http://localhost:5173（日志: tmp/web5173.log）"
fi

echo ''
echo '==> 启动完成。'
echo "    后端: http://localhost:$PORT  （管理员口令: $YUNXI_SECURITY_USER_PASSWORD）"
echo "    停止后端: lsof -nP -tiTCP:$PORT -sTCP:LISTEN | xargs -r kill"
