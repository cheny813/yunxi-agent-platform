#!/usr/bin/env bash
# yunxi 测试矩阵启动器（bash 版，与 scripts/run-tests.ps1 行为对齐）：
# 注入模型密钥环境变量后运行 Maven 测试。
#
# 框架 ModelProvider 直接读取环境变量（JVM 启动时缓存，测试进程内无法注入），
# 测试矩阵依赖一个 dev key 才能装配全链路上下文。本脚本从仓库根密钥文件
# （gitignored，不入库）读取 dev key 作为单一来源（不复制、不持久化），注入本次进程
# 环境后执行 Maven：
#   - DASHSCOPE_API_KEY  = dev key（DashScope 标准端点与 MaaS 专属判定端点共用）
#   - OPENAI_API_KEY     = dev key（OpenAI 兼容 provider）
#   - OPENAI_BASE_URL    = DashScope 兼容端点（qwen4-max 等新版模型）
# start-yunxi.sh 启动后端时仍以进程级强制覆盖同一 dev key，本脚本不影响其防劫持语义。
#
# 用法：
#   ./scripts/run-tests.sh                                  # 全 reactor 测试
#   ./scripts/run-tests.sh -pl yunxi-runtime -am test       # 单模块
#   ./scripts/run-tests.sh "-Dtest=AgentSpecPublishGateTest" test   # 指定测试类
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(dirname "$SCRIPT_DIR")"

if [[ $# -eq 0 ]]; then
    set -- test
fi

# 统一 JVM 输出编码为 UTF-8，消除 Maven 中文日志乱码。
export MAVEN_OPTS="-Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8"
export JAVA_TOOL_OPTIONS="$MAVEN_OPTS"

# 从本地密钥文件读取 dev key（单一来源，gitignored，不入库）；sh 与 ps1 两个密钥文件均可。
DEV_KEY=''
if [[ -f "$REPO_ROOT/local-dev-secrets.sh" ]]; then
    # shellcheck disable=SC1091
    . "$REPO_ROOT/local-dev-secrets.sh"
    DEV_KEY="${DevDashscopeKey:-}"
elif [[ -f "$REPO_ROOT/local-dev-secrets.ps1" ]]; then
    DEV_KEY="$(grep -E '^[[:space:]]*\$DevDashscopeKey' "$REPO_ROOT/local-dev-secrets.ps1" | head -1 \
        | sed -e "s/^[^=]*=[[:space:]]*['\"]//" -e "s/['\"][[:space:]]*$//")"
fi
if [[ -z "$DEV_KEY" ]]; then
    echo "未找到仓库根密钥文件（local-dev-secrets.sh / local-dev-secrets.ps1，gitignored）。" >&2
    echo "请创建其一并写入 DevDashscopeKey = '<your-dashscope-api-key>'。" >&2
    exit 1
fi

# 仅注入本次进程环境，传递给 Maven fork 的测试 JVM；不持久化。
export DASHSCOPE_API_KEY="$DEV_KEY"
export OPENAI_API_KEY="$DEV_KEY"
export OPENAI_BASE_URL='https://dashscope.aliyuncs.com/compatible-mode/v1'

echo "==> 测试环境已注入（dev key 来源: 仓库根密钥文件，仅本次进程生效）"
echo "==> mvn -o $*"

mvn -o "$@"
